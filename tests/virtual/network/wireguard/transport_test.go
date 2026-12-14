package wireguardsmoke

import (
	"bytes"
	"crypto/ecdh"
	"crypto/rand"
	"encoding/binary"
	"encoding/hex"
	"fmt"
	"net"
	"net/netip"
	"strconv"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"golang.zx2c4.com/wireguard/conn"
	"golang.zx2c4.com/wireguard/device"
	"golang.zx2c4.com/wireguard/tun/netstack"
)

var loopback = netip.MustParseAddr("127.0.0.1")

type loopbackEndpoint struct{ netip.AddrPort }

func (e loopbackEndpoint) ClearSrc()           {}
func (e loopbackEndpoint) SrcToString() string { return loopback.String() }
func (e loopbackEndpoint) DstToString() string { return e.String() }
func (e loopbackEndpoint) DstIP() netip.Addr   { return e.Addr() }
func (e loopbackEndpoint) SrcIP() netip.Addr   { return loopback }
func (e loopbackEndpoint) DstToBytes() []byte {
	encoded, _ := e.MarshalBinary()
	return encoded
}

// WireGuard's default bind listens on wildcard addresses. This test bind only
// accepts and sends datagrams on IPv4 loopback while using the real WG engine.
type loopbackBind struct {
	socket atomic.Pointer[net.UDPConn]
	nonce  []byte
	plain  atomic.Bool
	sent   [5]atomic.Uint64
}

func (b *loopbackBind) Open(port uint16) ([]conn.ReceiveFunc, uint16, error) {
	udp, err := net.ListenUDP("udp4", net.UDPAddrFromAddrPort(netip.AddrPortFrom(loopback, port)))
	if err != nil {
		return nil, 0, err
	}
	if !b.socket.CompareAndSwap(nil, udp) {
		udp.Close()
		return nil, 0, conn.ErrBindAlreadyOpen
	}
	receive := func(packets [][]byte, sizes []int, endpoints []conn.Endpoint) (int, error) {
		n, origin, err := udp.ReadFromUDPAddrPort(packets[0])
		if err != nil {
			return 0, err
		}
		sizes[0], endpoints[0] = n, loopbackEndpoint{origin}
		return 1, nil
	}
	return []conn.ReceiveFunc{receive}, udp.LocalAddr().(*net.UDPAddr).AddrPort().Port(), nil
}

func (b *loopbackBind) Close() error {
	if udp := b.socket.Swap(nil); udp != nil {
		return udp.Close()
	}
	return nil
}

func (b *loopbackBind) SetMark(mark uint32) error {
	if mark != 0 {
		return fmt.Errorf("nonzero socket marks are outside this test")
	}
	return nil
}

func (b *loopbackBind) BatchSize() int { return 1 }

func (b *loopbackBind) ParseEndpoint(text string) (conn.Endpoint, error) {
	address, err := netip.ParseAddrPort(text)
	if err != nil || address.Addr() != loopback || address.Port() == 0 {
		return nil, fmt.Errorf("expected a loopback IPv4 endpoint with a port")
	}
	return loopbackEndpoint{address}, nil
}

func (b *loopbackBind) Send(packets [][]byte, endpoint conn.Endpoint) error {
	address, ok := endpoint.(loopbackEndpoint)
	if !ok || address.Addr() != loopback {
		return conn.ErrWrongEndpointType
	}
	udp := b.socket.Load()
	if udp == nil {
		return net.ErrClosed
	}
	for _, packet := range packets {
		if len(packet) >= 4 {
			kind := binary.LittleEndian.Uint32(packet[:4])
			if kind > 0 && kind < uint32(len(b.sent)) {
				b.sent[kind].Add(1)
			}
		}
		if bytes.Contains(packet, b.nonce) {
			b.plain.Store(true)
		}
		if _, err := udp.WriteToUDPAddrPort(packet, address.AddrPort); err != nil {
			return err
		}
	}
	return nil
}

type peer struct {
	device *device.Device
	net    *netstack.Net
	key    *ecdh.PrivateKey
	bind   *loopbackBind
	vip    netip.Addr
	port   uint16
}

func newPeer(t *testing.T, virtualIP string, nonce []byte) peer {
	t.Helper()
	p := peer{vip: netip.MustParseAddr(virtualIP), bind: &loopbackBind{nonce: nonce}}
	private, err := ecdh.X25519().GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	p.key = private
	tun, network, err := netstack.CreateNetTUN([]netip.Addr{p.vip}, nil, 1420)
	if err != nil {
		t.Fatal(err)
	}
	p.net = network
	p.device = device.NewDevice(tun, p.bind, device.NewLogger(device.LogLevelSilent, ""))
	t.Cleanup(p.device.Close)
	if err := p.device.IpcSet("private_key=" + hex.EncodeToString(private.Bytes()) + "\n"); err != nil {
		t.Fatal("setting ephemeral key failed")
	}
	if err := p.device.Up(); err != nil {
		t.Fatal(err)
	}
	udp := p.bind.socket.Load()
	if udp == nil {
		t.Fatal("WireGuard did not open its loopback transport")
	}
	p.port = udp.LocalAddr().(*net.UDPAddr).AddrPort().Port()
	return p
}

func (p peer) link(t *testing.T, other peer) {
	t.Helper()
	config := fmt.Sprintf("public_key=%x\nallowed_ip=%s/32\nendpoint=%s\n",
		other.key.PublicKey().Bytes(), other.vip, netip.AddrPortFrom(loopback, other.port))
	if err := p.device.IpcSet(config); err != nil {
		t.Fatal("configuring the WireGuard peer failed")
	}
}

func (p peer) checkHandshake(t *testing.T) {
	t.Helper()
	state, err := p.device.IpcGet()
	if err != nil {
		t.Fatal("reading handshake state failed")
	}
	for _, line := range strings.Split(state, "\n") {
		if value, found := strings.CutPrefix(line, "last_handshake_time_sec="); found {
			if seconds, err := strconv.ParseInt(value, 10, 64); err == nil && seconds > 0 {
				return
			}
		}
	}
	t.Fatal("the peer has no completed WireGuard handshake")
}

func TestWireGuardLoopbackTransport(t *testing.T) {
	nonce := make([]byte, 32)
	if _, err := rand.Read(nonce); err != nil {
		t.Fatal(err)
	}
	first := newPeer(t, "100.96.4.1", nonce)
	second := newPeer(t, "100.96.4.2", nonce)
	if first.port == second.port {
		t.Fatal("UDP ports were not independently allocated")
	}
	first.link(t, second)
	second.link(t, first)

	receiver, err := second.net.ListenUDP(&net.UDPAddr{IP: second.vip.AsSlice()})
	if err != nil {
		t.Fatal(err)
	}
	defer receiver.Close()
	if err := receiver.SetReadDeadline(time.Now().Add(5 * time.Second)); err != nil {
		t.Fatal(err)
	}
	sender, err := first.net.DialUDP(nil, receiver.LocalAddr().(*net.UDPAddr))
	if err != nil {
		t.Fatal(err)
	}
	defer sender.Close()
	if _, err := sender.Write(nonce); err != nil {
		t.Fatal(err)
	}
	buffer := make([]byte, len(nonce)+1)
	n, origin, err := receiver.ReadFrom(buffer)
	if err != nil {
		t.Fatal(err)
	}
	remote, ok := origin.(*net.UDPAddr)
	if !ok || remote.AddrPort().Addr() != first.vip || !bytes.Equal(buffer[:n], nonce) {
		t.Fatal("received payload or virtual source IP did not match")
	}
	first.checkHandshake(t)
	second.checkHandshake(t)
	if first.bind.sent[1].Load() == 0 || second.bind.sent[2].Load() == 0 || first.bind.sent[4].Load() == 0 {
		t.Fatal("expected handshake initiation, response, and encrypted transport on loopback")
	}
	if first.bind.plain.Load() || second.bind.plain.Load() {
		t.Fatal("nonce appeared unencrypted on the underlying loopback transport")
	}
}
