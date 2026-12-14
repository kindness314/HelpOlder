"""Exercise the real viewer offline with a stalled response body or stop request."""
from pathlib import Path
from playwright.sync_api import sync_playwright, expect

raw = Path(__file__).resolve().parents[3] / 'app/src/main/res/raw'
with sync_playwright() as playwright:
    browser = playwright.chromium.launch(channel='msedge')
    for action in ('disconnect', 'timeout'):
        page = browser.new_page()
        page.route('**/*', lambda route: route.fulfill(path=raw / 'remote_page.html', content_type='text/html'))
        page.route('**/viewer.js', lambda route: route.fulfill(path=raw / 'remote_script.js', content_type='text/javascript'))
        page.route('**/viewer.css', lambda route: route.fulfill(path=raw / 'remote_style.css', content_type='text/css'))
        page.add_init_script('''
            let frames = 0;
            window.fetch = async (path, options) => {
                if (path === '/pair') return new Response('paired');
                if (path === '/stop') {
                    window.stopped = [document.querySelector('#screen').hidden, options.headers.Authorization];
                    return new Promise(() => {});
                }
                const body = ++frames === 1 ? '<svg xmlns="http://www.w3.org/2000/svg" width="5" height="5"/>' :
                    new ReadableStream({start(c) {
                        window.stalled = true;
                        options.signal.addEventListener('abort', () => c.error(new Error('timeout')));
                    }});
                return new Response(body, {headers: {'Content-Type': 'image/svg+xml',
                    'X-Family-Frame': '1.' + frames, 'X-Family-Control': '1'}});
            };
        ''')
        page.goto('https://viewer.invalid/#' + 'a' * 32)
        page.locator('#connect').click()
        page.wait_for_function('window.stalled === true', timeout=3000)
        screen = page.locator('#screen')
        expect(screen).to_be_visible()
        if action == 'disconnect':
            page.locator('#leave').click()
            assert page.evaluate('window.stopped') == [True, 'Bearer ' + 'a' * 32]
        expect(screen).to_be_hidden(timeout=5000)
        expect(page.locator('#leave')).to_be_hidden()
        page.close()
    browser.close()
print('Remote viewer checks passed')
