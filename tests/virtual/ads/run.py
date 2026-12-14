"""python tests/virtual/ads/run.py --serial EMULATOR_SERIAL (0.5 already installed)."""
import argparse
from contextlib import ExitStack
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[2]))
import build

APP = 'cn.helpolder.family'
VIDEO = 'com.qiyi.video'
SHOP = 'com.taobao.taobao'
SPORTS = 'com.zjwh.android_wh_physicalfitness'
MARKET = 'com.xiaomi.market'
MARKET_SEARCH = MARKET + '/.ui.SearchActivityPhone'
SPORTS_IDS = ('ad_container', 'ad_close_area', 'ad_close', 'animator_area', 'ad_icon_name',
              'ad_desc', 'ad_log', 'fl_native', 'ad_image_area', 'ad_image', 'home_banner', 'fl_banner_native',
              'cl_root', 'fl_container', 'tev_countdown')
SERVICE = APP + '/' + APP + '.AssistService'
UI_FILE = '/data/local/tmp/helpolder-virtual-ads.xml'


def wait_for(check, description):
    end = time.monotonic() + 6
    while time.monotonic() < end:
        if check():
            return
        time.sleep(.1)
    raise AssertionError(description)


def build_fixture(work, pkg):
    src = work / pkg
    (src/'res/values').mkdir(parents=True)
    ids = ''.join(f'<item type="id" name="{name}"/>' for name in SPORTS_IDS) if pkg == SPORTS else ''
    (src/'res/values/strings.xml').write_text(f'<resources>{ids}</resources>', encoding='utf-8')
    (src/'java').mkdir()
    shutil.copy(HERE/'Fixture.java', src/'java/Fixture.java')
    activities = '<activity android:name="fixture.Fixture" android:exported="true">'
    if pkg == SPORTS:
        activities += ('<intent-filter><action android:name="android.intent.action.MAIN"/>'
                       '<category android:name="android.intent.category.LAUNCHER"/></intent-filter>')
    activities += '</activity>'
    if pkg == SPORTS:
        activities += '<activity android:name=".mvi.splash.SplashActivity" android:exported="true"/>'
        (src/'java'/'SplashActivity.java').write_text(
            f'package {SPORTS}.mvi.splash; public class SplashActivity extends fixture.Fixture {{}}', encoding='utf-8')
    if pkg == MARKET:
        for name in ('JoinActivity', 'SearchActivityPhone'):
            activities += f'<activity android:name=".ui.{name}" android:exported="true"/>'
            (src/'java'/f'{name}.java').write_text(
                f'package {MARKET}.ui; public class {name} extends fixture.Fixture {{}}', encoding='utf-8')
    (src/'AndroidManifest.xml').write_text(f'<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="{pkg}"><uses-sdk android:minSdkVersion="26" android:targetSdkVersion="35"/><application android:label="QA ad fixture">{activities}</application></manifest>', encoding='utf-8')
    return build.build(source=src, output=work / f'ads-{pkg}.apk')


def run(serial, sports_only=False, market_only=False):
    def adb(*args):
        return subprocess.check_output(['adb', '-s', serial, *map(str, args)]).decode('utf-8').strip()

    def shell(*args):
        return adb('shell', *args)

    if shell('getprop', 'ro.kernel.qemu') != '1' and shell('getprop', 'ro.boot.qemu') != '1':
        raise RuntimeError('An Android emulator is required')
    packages = shell('pm', 'list', 'packages').splitlines()
    fixtures = (SPORTS, MARKET) if market_only else (SPORTS,) if sports_only else (SHOP, VIDEO, SPORTS)
    if f'package:{APP}' not in packages or any(f'package:{p}' in packages for p in fixtures):
        raise RuntimeError('Requires installed family app and absent fixture packages')

    def ui():
        shell('uiautomator', 'dump', UI_FILE)
        return list(ET.fromstring(adb('exec-out', 'cat', UI_FILE)).iter('node'))

    def tap(node):
        x, y, r, b = map(int, re.findall(r'\d+', node.get('bounds')))
        shell('input', 'tap', (x+r)//2, (y+b)//2)

    def settings_page():
        shell('am', 'start', '-W', '-n', APP+'/.MainActivity')

    def setting(text, enabled, kind):
        settings_page()
        for _ in range(5):
            choices = ui()
            node = next((n for n in choices if n.get('class') == kind and n.get('text') == text), None)
            if node is not None:
                was = node.get('checked') == 'true'
                if was != enabled:
                    tap(node)
                return was
            shell('input', 'swipe', 520, 1800, 520, 850, 300)
        raise AssertionError(text)

    def launch(mode, pkg=VIDEO, activity='fixture.Fixture'):
        for fixture in fixtures:
            shell('am', 'force-stop', fixture)
        intent = ('-a', 'android.intent.action.MAIN', '-c', 'android.intent.category.LAUNCHER') if pkg == SPORTS else ()
        shell('am', 'start', '-W', *intent, '-n', pkg+'/'+activity, '--es', 'mode', mode)

    def resumed(component):
        return any('topResumedActivity=' in line and component + ' ' in line
                   for line in shell('dumpsys', 'activity', 'activities').splitlines())

    def active(pkg):
        return resumed(pkg+'/fixture.Fixture')

    def has_overlay():
        return any('ty=ACCESSIBILITY_OVERLAY' in window and APP in window
                   for window in shell('dumpsys', 'window', 'windows').split('  Window #'))

    def market_scenarios():
        launch('market-delayed', SPORTS)
        wait_for(lambda: resumed(MARKET_SEARCH), 'Expected Market Search landing')
        wait_for(lambda: active(SPORTS), 'Expected automatic return to Sportsworld')
        time.sleep(1.2)
        assert active(SPORTS) and not has_overlay(), 'Sportsworld did not remain in the foreground without an overlay'
        print('PASS Sportsworld returned automatically after a late update in the same foreground window', flush=True)
        for scenario in ('market-wrong', 'market-tap', 'off'):
            if scenario == 'off':
                setting('关', True, 'android.widget.RadioButton')
                wait_for(bound, 'Service did not bind for off mode')
            launch('market' if scenario == 'off' else scenario, SPORTS)
            if scenario == 'market-tap':
                node = next(n for n in ui() if n.get('text') == 'QA open Market')
                # Recreate Sportsworld after UI Automator so the service observes a fresh source.
                wait_for(bound, 'Service did not rebind before deliberate launch')
                launch(scenario, SPORTS)
                time.sleep(.5)
                tap(node)
            landing = MARKET+'/fixture.Fixture' if scenario == 'market-wrong' else MARKET_SEARCH
            wait_for(lambda: resumed(landing), 'Expected Market landing for ' + scenario)
            time.sleep(.8)
            assert resumed(landing) and not has_overlay(), 'Unexpected return or overlay for ' + scenario
            print('PASS Sportsworld Market left alone for ' + scenario, flush=True)

    def restored(key, value):
        if value == 'null':
            shell('settings', 'delete', 'secure', key)
        else:
            shell('settings', 'put', 'secure', key, value)

    with ExitStack() as clean:
        clean.callback(shell, 'rm', '-f', UI_FILE)
        old_active = shell('settings','get','secure','accessibility_enabled')
        old_services = shell('settings','get','secure','enabled_accessibility_services')
        if old_services not in ('null','',SERVICE):
            raise RuntimeError('Use an isolated emulator without other accessibility services')
        clean.callback(restored, 'accessibility_enabled', old_active)
        clean.callback(restored, 'enabled_accessibility_services', old_services)
        with tempfile.TemporaryDirectory(dir=HERE) as tmp:
            for pkg in fixtures:
                adb('install', build_fixture(Path(tmp), pkg))
                clean.callback(adb, 'uninstall', pkg)
        settings_page()
        choices = [n for n in ui() if n.get('class') == 'android.widget.RadioButton']
        assert {n.get('text') for n in choices} == {'关', '自动返回'}, 'Only Off and automatic return should be selectable'
        old_mode = next(n.get('text') for n in choices if n.get('checked') == 'true')
        clean.callback(setting,old_mode,True,'android.widget.RadioButton')
        skip = '自动跳过支持应用的开屏广告'
        old_skip = setting(skip,True,'android.widget.Switch')
        clean.callback(setting,skip,old_skip,'android.widget.Switch')
        setting('自动返回',True,'android.widget.RadioButton')
        shell('settings','put','secure','enabled_accessibility_services',SERVICE)
        shell('settings','put','secure','accessibility_enabled','1')
        bound = lambda: any('Bound services:' in line and '家人助手' in line for line in shell('dumpsys','accessibility').splitlines())
        wait_for(bound,'Service did not bind')
        if market_only:
            market_scenarios()
            return
        for mode, activity, expected in (
                ('splash-exact', '.mvi.splash.SplashActivity', 'QA sports splash skipped'),
                ('splash-right', '.mvi.splash.SplashActivity', 'QA sports splash skipped'),
                ('splash-lookalike', '.mvi.splash.SplashActivity', 'QA sports home'),
                ('splash-ambiguous', '.mvi.splash.SplashActivity', 'QA sports home'),
                ('splash-wrong-container', '.mvi.splash.SplashActivity', 'QA sports home'),
                ('splash-wrong-id', '.mvi.splash.SplashActivity', 'QA sports home'),
                ('splash-exact', 'fixture.Fixture', 'QA sports splash skipped')):
            launch(mode, SPORTS, activity)
            time.sleep(.6)
            assert any(n.get('text') == expected for n in ui()), f'{activity} / {mode} expected {expected}'
            wait_for(bound, 'Service did not rebind after splash inspection')
        print('PASS only the unique scoped Sportsworld countdown was skipped, on either side', flush=True)
        launch('guards', SPORTS)
        time.sleep(.5)
        guard_nodes = ui()
        assert any(n.get('text') == 'QA sports home' for n in guard_nodes), 'A guarded control was clicked'
        assert sum(n.get('content-desc') == '关闭' for n in guard_nodes) == 5, 'Missing guarded controls'
        print('PASS sports ordinary, horizontal and ambiguous controls stayed put', flush=True)
        wait_for(bound, 'Service did not rebind after UI inspection')
        launch('unwrapped', SPORTS)
        time.sleep(.5)
        unwrapped_nodes = ui()
        assert any(n.get('text') == 'QA sports home' for n in unwrapped_nodes), 'Unwrapped strip or non-important close was clicked'
        print('PASS unwrapped strip and non-important close stayed open', flush=True)
        wait_for(bound, 'Service did not rebind after UI inspection')
        for mode in ('sequence', 'sequence-right'):
            launch(mode, SPORTS)
            # UI Automator pauses the service. Let all four event-driven closes settle first.
            time.sleep(2)
            sequence_nodes = ui()
            assert any(n.get('text') == 'QA first card reappeared' for n in sequence_nodes), f'{mode}: expected both cards to close once in order'
            assert sum(n.get('content-desc') == '关闭' for n in sequence_nodes) == 3, f'{mode}: expected the original card to stay open'
            wait_for(bound, 'Service did not rebind after UI inspection')
        print('PASS three sports placements closed in order on either side and the reappearing card stayed open', flush=True)
        launch('duplicates', SPORTS)
        time.sleep(.8)
        duplicate_nodes = ui()
        assert any(n.get('text') == 'QA new content event' for n in duplicate_nodes), 'Expected a fresh event after first click'
        assert any(n.get('text') == 'QA clicked once' for n in duplicate_nodes), 'Same close control was clicked again'
        print('PASS sports close was consumed once across repeated content events', flush=True)
        if sports_only:
            return
        wait_for(bound, 'Service did not rebind after UI inspection')
        launch('close');time.sleep(.8)
        assert any(n.get('text')=='QA ad skipped' for n in ui()), 'Skip action did not dismiss the fixture'
        print('PASS accessible skip dismissed fixture ad',flush=True)
        wait_for(bound,'Service did not rebind after UI inspection')
        launch('shake');wait_for(lambda:active(SHOP),'Expected shopping landing');wait_for(lambda:active(VIDEO),'Expected no-touch return')
        time.sleep(.6)
        assert active(VIDEO), 'Returned video did not stay in the foreground'
        print('PASS shake-like redirect returned to original video',flush=True)
        for mode in ('ordinary','manual'):
            launch(mode)
            if mode=='manual':
                time.sleep(.35);shell('input','tap',540,585)
            wait_for(lambda:active(SHOP),'Expected deliberate landing')
            time.sleep(1.5);assert active(SHOP),mode
            print('PASS '+mode+' navigation stayed on destination',flush=True)
        setting('关', True, 'android.widget.RadioButton');wait_for(bound, 'Service did not bind for Off mode')
        launch('shake');wait_for(lambda: active(SHOP), 'Expected shopping landing with return Off')
        time.sleep(1.5)
        assert active(SHOP) and not has_overlay(), 'Off mode interfered with the shopping landing'
        print('PASS Off leaves shopping redirects alone', flush=True)


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial',required=True)
    parser.add_argument('--sports-only', action='store_true')
    parser.add_argument('--market-only', action='store_true')
    args = parser.parse_args()
    run(args.serial, args.sports_only, args.market_only)
