'use strict';
const statusText = document.getElementById('status');
const connect = document.getElementById('connect');
const leave = document.getElementById('leave');
const screen = document.getElementById('screen');
let token = location.hash.slice(1);
if (location.hash) history.replaceState(null, '', location.pathname);
const client = Array.from(crypto.getRandomValues(new Uint8Array(16)), b => b.toString(16).padStart(2, '0')).join('');
const valid = /^[a-f0-9]{32}$/.test(token);
if (!valid) {
    statusText.textContent = '需要本次协助的完整链接。请由家人重新提供。';
    connect.hidden = true;
}
let running = false, frame = null, objectUrl = null, drag = null, allowed = false;
const delay = ms => new Promise(resolve => setTimeout(resolve, ms));
const requests = new Set();
async function request(path, method, gesture, secret = token) {
    const headers = { Authorization: 'Bearer ' + secret, 'X-Family-Client': client };
    if (gesture) headers['X-Family-Gesture'] = gesture;
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 4000);
    if (path !== '/stop') requests.add(controller);
    try {
        const response = await fetch(path, { method, headers, cache: 'no-store', redirect: 'error',
            keepalive: path === '/stop', signal: controller.signal });
        const next = response.headers.get('X-Family-Frame');
        let blob;
        if (path === '/frame' && response.status === 200 && next && next !== frame) {
            blob = await response.blob();
        } else if (response.body) await response.body.cancel();
        return { response, next, blob };
    } finally {
        clearTimeout(timer);
        requests.delete(controller);
    }
}
function clearScreen() {
    screen.hidden = true;
    screen.removeAttribute('src');
    if (objectUrl) URL.revokeObjectURL(objectUrl);
    objectUrl = null;
    frame = drag = null;
    allowed = false;
    screen.classList.remove('control');
}
function stop(message) {
    const notify = running;
    const secret = token;
    running = false;
    token = '';
    clearScreen();
    leave.hidden = true;
    statusText.textContent = message;
    for (const controller of requests) controller.abort();
    if (notify) request('/stop', 'POST', null, secret).catch(() => {});
}
connect.addEventListener('click', async () => {
    if (!valid || running || !token) return;
    running = true;
    connect.hidden = true;
    leave.hidden = false;
    statusText.textContent = '等待手机上的家人确认。连接码 ' + client.slice(0, 8);
    try {
        const expires = performance.now() + 45000;
        while (running) {
            const { response } = await request('/pair', 'POST');
            if (response.ok && response.status === 200) break;
            if (response.status !== 202 || performance.now() >= expires) throw new Error();
            await delay(850);
        }
        while (running) {
            const { response, next, blob } = await request('/frame', 'GET');
            if (!running) break;
            if (response.status === 204) {
                clearScreen();
                statusText.textContent = '已连接，等待手机屏幕画面。';
            } else {
                if (!response.ok || !next) throw new Error();
                if (next !== frame) {
                    allowed = false;
                    drag = null;
                    const url = URL.createObjectURL(blob);
                    const image = new Image();
                    try {
                        image.src = url;
                        await image.decode();
                        if (!running) { URL.revokeObjectURL(url); break; }
                        screen.src = url;
                        if (objectUrl) URL.revokeObjectURL(objectUrl);
                        objectUrl = url;
                        frame = next;
                        screen.hidden = false;
                    } catch (error) { URL.revokeObjectURL(url); throw error; }
                }
                allowed = response.headers.get('X-Family-Control') === '1';
                if (!allowed) drag = null;
                screen.classList.toggle('control', allowed);
                statusText.textContent = allowed ? '已获准操作。可在画面上点按或滑动。' : '正在查看手机屏幕。';
            }
            await delay(330);
        }
    } catch (error) {
        if (running) stop('连接已结束或不可用。请与家人确认，再开启新的协助。');
    }
});
leave.addEventListener('click', () => stop('你已断开连接。'));
function point(event) {
    const b = screen.getBoundingClientRect();
    return [(event.clientX - b.left) / b.width, (event.clientY - b.top) / b.height]
        .map(n => Math.max(0, Math.min(10000, Math.round(n * 10000))));
}
screen.addEventListener('pointerdown', event => {
    if (!running || !allowed || !frame || !event.isPrimary || event.button !== 0) return;
    event.preventDefault();
    drag = { id: event.pointerId, frame, start: point(event), time: performance.now() };
    screen.setPointerCapture(event.pointerId);
});
screen.addEventListener('pointercancel', () => { drag = null; });
screen.addEventListener('pointerup', event => {
    if (!drag || drag.id !== event.pointerId) return;
    const action = drag;
    drag = null;
    if (!running || !allowed || !frame) return;
    const end = point(event);
    const ms = Math.max(55, Math.min(600, Math.round(performance.now() - action.time)));
    request('/gesture', 'POST', [action.frame, ...action.start, ...end, ms].join(',')).catch(() => {});
});
window.addEventListener('pagehide', () => stop('你已断开连接。'));
