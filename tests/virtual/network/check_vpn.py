"""Run with Python, OpenSSL, Playwright and Edge after installing HelpOlder on a QA emulator.

Use: python tests/virtual/network/check_vpn.py --serial SERIAL
The host probe uses a disposable Android byte relay to the real Android TUN address.
This tests VPN address selection and TLS bind, not WireGuard, Headscale, or peer routing.
"""
import argparse
import base64
import hashlib
import pathlib
import re
import secrets
import socket
import ssl
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as XML
from urllib.parse import urlsplit

from playwright.sync_api import expect, sync_playwright

ROOT = pathlib.Path(__file__).resolve().parents[3]
FIXTURE = pathlib.Path(__file__).resolve().parent / 'fixture'
VPN = 'cn.helpolder.qa.vpn'
FAMILY = 'cn.helpolder.family'
ASSIST = FAMILY + '/' + FAMILY + '.AssistService'
ADDRESS = '100.96.4.2'
DUMP = '/data/local/tmp/helpolder-vpn-test.xml'


class Emulator:
    def __init__(self, serial):
        self.cmd = ['adb', '-s', serial]
        if self.shell('getprop', 'ro.kernel.qemu').strip() != '1':
            raise ValueError('The selected device is not an emulator')

    def adb(self, *args):
        return subprocess.check_output(self.cmd + list(args), stderr=subprocess.DEVNULL, timeout=20).decode('utf-8', 'replace')

    def shell(self, *args):
        return self.adb('shell', *args)

    def nodes(self):
        self.shell('uiautomator', 'dump', DUMP)
        return list(XML.fromstring(self.adb('exec-out', 'cat', DUMP)).iter('node'))

    def tap(self, node):
        left, top, right, bottom = map(int, re.findall(r'\d+', node.get('bounds')))
        self.shell('input', 'tap', str((left + right) // 2), str((top + bottom) // 2))

    def click(self, *labels, prefix=False, scroll=False):
        for _ in range(5):
            for node in self.nodes():
                name = node.get('text', '')
                if node.get('enabled') == 'true' and any(name.startswith(x) if prefix else name == x for x in labels):
                    self.tap(node)
                    return
            if scroll:
                self.shell('input', 'swipe', '520', '1950', '520', '850', '320')
        raise AssertionError('Expected test control is missing')

    def launch(self, activity):
        self.shell('am', 'start', '-W', '-n', activity)

    def setting(self, key):
        return self.shell('settings', 'get', 'secure', key).strip()

    def set_setting(self, key, value):
        if value in ('', 'null'):
            self.shell('settings', 'delete', 'secure', key)
        else:
            self.shell('settings', 'put', 'secure', key, value)


def make_fixture(out):
    sys.path.insert(0, str(ROOT))
    import build
    return build.build(source=FIXTURE, output=out / 'network-vpn.apk')


def wait(check, seconds=6):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        if check():
            return
        time.sleep(.15)
    raise AssertionError('Expected emulator state did not appear')


def pairing_screen(device):
    device.launch(FAMILY + '/.MainActivity')
    device.click('找家人帮忙')
    device.click('开始共享屏幕')
    device.click('私人 VPN · ' + ADDRESS)
    choices = {'Allow', '允许', 'Start now', '立即开始', 'Share screen', 'Share', '开始', 'Start'}
    for _ in range(10):
        nodes = device.nodes()
        texts = [node.get('text', '') for node in nodes]
        url = next((text for text in texts if text.startswith('https://') and '#' in text), '')
        fingerprint = next((text for text in texts if re.fullmatch(r'[a-fA-F0-9: ]{64,96}', text)), '')
        if url and fingerprint:
            target = urlsplit(url)
            assert target.hostname == ADDRESS, 'App did not bind the selected VPN address'
            return url, re.sub('[^a-fA-F0-9]', '', fingerprint).lower(), target
        for node in nodes:
            if node.get('clickable') == 'true' and node.get('text') in choices:
                device.tap(node)
                break
    raise AssertionError('App did not obtain screen sharing consent or show the VPN URL')


def certificate_pin(relay_port, advertised_host, fingerprint):
    # Probe the certificate without using a token. Edge bypasses its default CA store only for this verified key.
    context = ssl._create_unverified_context()
    with socket.create_connection(('127.0.0.1', relay_port), timeout=6) as conn:
        with context.wrap_socket(conn, server_hostname=advertised_host) as tls:
            cert = tls.getpeercert(binary_form=True)
    assert hashlib.sha256(cert).hexdigest() == fingerprint, 'Fingerprint differs from device display'
    pem = subprocess.check_output(['openssl', 'x509', '-inform', 'DER', '-pubkey', '-noout'], input=cert)
    der = subprocess.check_output(['openssl', 'pkey', '-pubin', '-outform', 'DER'], input=pem)
    return base64.b64encode(hashlib.sha256(der).digest()).decode('ascii')


def browser_flow(device, url, target, relay_port, pin):
    with sync_playwright() as play:
        browser = play.chromium.launch(channel='msedge', args=[
            '--no-proxy-server', '--ignore-certificate-errors-spki-list=' + pin,
            f'--host-resolver-rules=MAP {target.hostname}:{target.port} 127.0.0.1:{relay_port}'])
        page = browser.new_page()
        page.set_default_timeout(8000)
        page.goto(url)
        page.get_by_role('button', name='已核对指纹，请求连接').click()
        status, screen = page.locator('#status'), page.locator('#screen')
        expect(status).to_contain_text('等待手机上的家人确认')
        expect(screen).to_be_hidden()
        device.click('确认家人查看屏幕', scroll=True)
        device.launch(FAMILY + '/.MainActivity')
        expect(screen).to_be_visible()
        assert screen.evaluate('image => image.naturalWidth') > 100
        expect(status).to_contain_text('正在查看')
        print('PASS VPN-bound browser waits for local approval and receives view-only frames', flush=True)

        device.click('找家人帮忙')
        device.click('允许家人操作')
        device.click('确认允许操作')
        device.shell('monkey', '-p', 'com.google.android.deskclock', '1')
        device.shell('input', 'tap', '324', '2220')
        control = re.compile(r'\bcontrol\b')
        expect(screen).to_have_class(control)
        page.wait_for_timeout(900)
        viewer = screen.bounding_box()
        screen.click(position={'x': viewer['width'] * .70, 'y': viewer['height'] * .93})
        page.wait_for_timeout(700)
        assert any(n.get('content-desc') == 'Stopwatch' and n.get('selected') == 'true' for n in device.nodes())
        print('PASS VPN-bound browser tap switched emulator Clock to Stopwatch after separate approval', flush=True)

        # Hierarchy dumps may interrupt accessibility. Capture the shared location while control is revoked,
        # then regrant and invoke revoke with a direct tap, without another hierarchy dump.
        device.launch(FAMILY + '/.MainActivity')
        device.click('找家人帮忙')
        button = next(n for n in device.nodes() if n.get('text') == '允许家人操作')
        device.tap(button)
        device.click('确认允许操作')
        device.shell('monkey', '-p', 'com.google.android.deskclock', '1')
        expect(screen).to_have_class(control)
        device.launch(FAMILY + '/.RemoteAssistActivity')
        time.sleep(.8)
        device.tap(button)
        time.sleep(.45)
        device.launch(FAMILY + '/.MainActivity')
        expect(screen).not_to_have_class(control)
        device.click('找家人帮忙')
        device.click('结束协助')
        expect(screen).to_be_hidden()
        expect(status).to_contain_text('结束')
        print('PASS local revoke and stop reached VPN-bound browser', flush=True)
        browser.close()


def main(serial):
    device = Emulator(serial)
    if f'package:{VPN}' in device.shell('pm', 'list', 'packages', VPN).splitlines():
        raise ValueError('The disposable VPN fixture package is already installed')
    if device.setting('always_on_vpn_app') not in ('', 'null') or re.search(r'\b(?:tun\d+|wg\d+|tailscale\w*)\b', device.shell('ip', 'addr')):
        raise ValueError('Use an isolated emulator without an existing VPN')
    if 'Physical size: 1080x2400' not in device.shell('wm', 'size'):
        raise ValueError('Clock validation expects a 1080x2400 QA emulator')
    prior = {key: device.setting(key) for key in ('enabled_accessibility_services', 'accessibility_enabled')}
    if prior['enabled_accessibility_services'] not in ('', 'null', ASSIST):
        raise ValueError('Use an isolated emulator without other accessibility services')
    installed = False
    forwarded = None
    try:
        with tempfile.TemporaryDirectory(dir=ROOT / '.android-build') as temp:
            device.adb('install', str(make_fixture(pathlib.Path(temp))))
            installed = True
        # Test-only approval. The fixture presents the normal Android VPN consent dialog.
        device.launch(VPN + '/.ConsentActivity')
        device.click('OK', '确定')
        wait(lambda: re.search(r'inet 100\.96\.4\.2/32\b', device.shell('ip', '-4', 'addr')))
        print('PASS Android VPN service created TUN with 100.96.4.2/32', flush=True)
        device.shell('am', 'force-stop', FAMILY)
        device.set_setting('enabled_accessibility_services', ASSIST)
        device.set_setting('accessibility_enabled', '1')
        wait(lambda: any('Bound services:' in line and 'Service[label=家人助手,' in line
                         for line in device.shell('dumpsys', 'accessibility').splitlines()))
        url, fingerprint, target = pairing_screen(device)
        namespace = 'helpolder-vpn-' + secrets.token_hex(8)
        device.shell('am', 'start', '-W', '-n', VPN + '/.ConsentActivity', '--ei', 'port', str(target.port), '--es', 'relay', namespace)
        forwarded = int(device.adb('forward', 'tcp:0', 'localabstract:' + namespace).strip())
        device.launch(FAMILY + '/.RemoteAssistActivity')
        port = forwarded
        pin = certificate_pin(port, target.hostname, fingerprint)
        print('PASS real VPN IP accepts HTTPS and its certificate matches the displayed fingerprint', flush=True)
        browser_flow(device, url, target, port, pin)
    finally:
        if forwarded is not None:
            device.adb('forward', '--remove', f'tcp:{forwarded}')
        if installed:
            device.adb('uninstall', VPN)
            wait(lambda: ADDRESS not in device.shell('ip', '-4', 'addr'))
        device.shell('am', 'force-stop', FAMILY)
        for key, value in prior.items():
            device.set_setting(key, value)
        device.shell('rm', '-f', DUMP)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial', required=True, help='QA emulator serial from adb devices')
    try:
        main(parser.parse_args().serial)
    except Exception as failure:
        # Browser error messages can contain the full pairing URL. Do not print them.
        print(f'VPN acceptance failed: {type(failure).__name__}', file=sys.stderr)
        sys.exit(1)
