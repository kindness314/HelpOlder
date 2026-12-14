import argparse, re, socket, ssl, hashlib, base64, time
from contextlib import ExitStack
from urllib.parse import urlsplit
import subprocess
from remote_device import adb,shell,nodes,click,tapnode,clean,select_emulator
PKG='cn.helpolder.family'; assist=PKG+'/'+PKG+'.AssistService'
def ui():return [n.get('text','') for n in nodes()]
def info():
    for i in range(5):
        texts=ui();urls=[t for t in texts if re.search('https://',t) and '#' in t];finger=[t for t in texts if re.fullmatch('[a-fA-F0-9: ]{64,96}',t)]
        if urls and finger:return re.search(r'https://[^\s]+',urls[0]).group(),re.sub('[^a-fA-F0-9]','',finger[0]).lower()
        time.sleep(.3)
    raise RuntimeError('Session link or fingerprint is missing')
def capture():
    click('开始共享屏幕');
    for _ in range(6):
        ns=nodes();labels=[n.get('text','') for n in ns]
        if any('https://' in t and '#' in t for t in labels):return
        for label in ('Allow','允许','Start now','立即开始','Share screen','Share','开始','Start'):
            found=next((n for n in ns if n.get('text','').casefold()==label.casefold() and n.get('clickable')=='true'),None)
            if found is not None:tapnode(found);break
        else:
            time.sleep(.25)
    raise RuntimeError('Capture consent unresolved')
def main(serial):
    from playwright.sync_api import sync_playwright, expect
    select_emulator(serial)
    prior = shell('settings','get','secure','enabled_accessibility_services').strip()
    if prior not in ('', 'null', assist):
        raise RuntimeError('Use an emulator without other accessibility services')
    enabled = shell('settings','get','secure','accessibility_enabled').strip()
    with socket.socket() as sock:sock.bind(('127.0.0.1',0));hostport=sock.getsockname()[1]
    with ExitStack() as cleanup:
        cleanup.callback(clean)
        for key, value in [('accessibility_enabled', enabled), ('enabled_accessibility_services', prior)]:
            if value == 'null':
                cleanup.callback(shell, 'settings', 'delete', 'secure', key)
            else:
                cleanup.callback(shell, 'settings', 'put', 'secure', key, "''" if not value else value)
        cleanup.callback(shell, 'am', 'force-stop', PKG)
        shell('am','force-stop',PKG)
        shell('settings','put','secure','enabled_accessibility_services',assist);shell('am','start','-W','-n',PKG+'/.MainActivity');click('找家人帮忙');capture();url,fp=info();target=urlsplit(url)
        assert target.hostname=='10.0.2.15','Console forwarding requires the emulator Ethernet address'
        result=adb('emu','redir','add',f'tcp:{hostport}:{target.port}');assert 'OK' in result
        cleanup.callback(adb, 'emu', 'redir', 'del', f'tcp:{hostport}')
        ctx=ssl._create_unverified_context();
        with socket.create_connection(('127.0.0.1',hostport),timeout=5) as conn:
            with ctx.wrap_socket(conn,server_hostname=target.hostname) as tls:cert=tls.getpeercert(binary_form=True)
        assert hashlib.sha256(cert).hexdigest()==fp,'Device and served certificate differ'
        pub=subprocess.check_output(['openssl','x509','-inform','DER','-pubkey','-noout'],input=cert);key=subprocess.check_output(['openssl','pkey','-pubin','-outform','DER'],input=pub);pin=base64.b64encode(hashlib.sha256(key).digest()).decode();print('PASS session certificate matches phone fingerprint',flush=True)
        with sync_playwright() as p:
            browser=p.chromium.launch(channel='msedge',args=[f'--host-resolver-rules=MAP {target.hostname}:{target.port} 127.0.0.1:{hostport}', '--no-proxy-server','--ignore-certificate-errors-spki-list='+pin]);page=browser.new_page();page.set_default_timeout(8000)
            page.goto(url); page.get_by_role('button',name='已核对指纹，请求连接').click();page.wait_for_timeout(600);assert page.locator('#screen').is_hidden();click('确认家人查看屏幕');page.wait_for_timeout(1200)
            shell('am','start','-W','-n',PKG+'/.MainActivity');page.locator('#screen').wait_for(state='visible');assert page.locator('#screen').evaluate('e=>e.naturalWidth')>100;assert '查看' in page.locator('#status').inner_text();print('PASS real desktop browser receives consented Android frames in view-only mode',flush=True)
            click('找家人帮忙');click('允许家人操作');click('确认允许操作')
            shell('monkey','-p','com.google.android.deskclock','1')
            shell('input','tap','324','2220')
            screen=page.locator('#screen');expect(screen).to_have_class(re.compile(r'\bcontrol\b'),timeout=8000)
            page.wait_for_timeout(900);box=screen.bounding_box()
            screen.click(position={'x':box['width']*.70,'y':box['height']*.93},timeout=8000)
            page.wait_for_timeout(700)
            assert any(n.get('content-desc')=='Stopwatch' and n.get('selected')=='true' for n in nodes()), 'Stopwatch tab was not selected'
            print('PASS browser tap opened Android Clock stopwatch after local control approval',flush=True)
            # The hierarchy dump above temporarily interrupts the accessibility service.
            shell('am','start','-W','-n',PKG+'/.MainActivity');click('找家人帮忙')
            revoke_area=next(n for n in nodes() if n.get('text')=='允许家人操作')
            tapnode(revoke_area);click('确认允许操作')
            shell('monkey','-p','com.google.android.deskclock','1')
            expect(screen).to_have_class(re.compile(r'\bcontrol\b'),timeout=8000)
            shell('am','start','-W','-n',PKG+'/.RemoteAssistActivity')
            time.sleep(.8);tapnode(revoke_area);time.sleep(.45)
            shell('am','start','-W','-n',PKG+'/.MainActivity');expect(screen).not_to_have_class(re.compile(r'\bcontrol\b'),timeout=8000)
            click('找家人帮忙');click('结束协助');expect(screen).to_be_hidden(timeout=8000)
            expect(page.locator('#status')).to_contain_text('结束',timeout=8000)
            print('PASS Android revocation and local stop disconnect browser',flush=True);browser.close()
if __name__=='__main__':
    parser = argparse.ArgumentParser(description='Check remote viewing and locally approved control on QEMU')
    parser.add_argument('--serial', required=True)
    main(parser.parse_args().serial)
