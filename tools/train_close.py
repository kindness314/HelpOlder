"""Train the floating-ad X classifier with NumPy and Pillow. Run python tools/train_close.py.

Cache only public PNG inputs under .android-build. Local captures are evaluation only.
Sources: google/material-design-icons (Apache-2.0), madeye/vlm-bench (MIT, Max Lv).
"""
from concurrent.futures import ThreadPoolExecutor
import argparse
from pathlib import Path
import hashlib
import os
import urllib.request

os.environ.setdefault('OPENBLAS_NUM_THREADS', '1')
import numpy as np
from PIL import Image

ROOT = Path(__file__).resolve().parents[1]
DATA = ROOT / '.android-build/close-data'
MODEL = ROOT / 'tools/floating_close.bin'
ICONS = 'google/material-design-icons/10ecc14790612ca8fd164e3f4ffe9c16fc50d5b7/png'
BENCH = 'madeye/vlm-bench/4543959b9aa3f4603b62d0d898e70242ba56e027'
SOURCES = ('navigation/close navigation/cancel content/clear content/add navigation/expand_more '
           'navigation/check navigation/arrow_back action/done action/search content/remove navigation/menu navigation/refresh')
UI = 'calc calendar camera chrome1 chrome2 clock dialer display drawer home1 messages playstore recents settings1 settings2 wifi'


def inputs():
    for item in SOURCES.split():
        name = item.split('/')[-1]
        for style, prefix in [('materialicons', 'baseline'), ('materialiconsround', 'round'), ('materialiconssharp', 'sharp')]:
            yield DATA / 'icons' / f'{name}-{prefix}.png', f'{ICONS}/{item}/{style}/48dp/2x/{prefix}_{name}_black_48dp.png'
    for name in UI.split():
        yield DATA / 'neg_shots' / f'{name}.png', f'{BENCH}/neg_shots/{name}.png'
    for folder, names in [('real_shots', 'douban_000_gt hupu_001_gt'),
                          ('testset', 'bc_pill br_bare br_pill tl_pill_3 tl_pill_3_alt tl_ring tr_bare_skip '
                                      'tr_light tr_outline tr_pill_5 tr_pill_5_alt tr_pill_ad tr_ring tr_ring_alt '
                                      'tr_ring_num tr_ring_num_alt tr_seg tr_tiny tr_tiny_alt tr_wifi')]:
        for name in names.split():
            yield DATA / folder / f'{name}.png', f'{BENCH}/{folder}/{name}.png'


def download(pair):
    path, url = pair
    if not path.exists():
        path.parent.mkdir(parents=True, exist_ok=True)
        with urllib.request.urlopen('https://raw.githubusercontent.com/' + url, timeout=30) as response:
            data = response.read()
        if not data.startswith(b'\x89PNG\r\n\x1a\n'):
            raise ValueError(url)
        path.write_bytes(data)


def encode(a):
    a = np.asarray(a, dtype=np.float32).reshape(-1, 169)
    a -= a.mean(axis=1, keepdims=True)
    return a / np.maximum(1e-5, np.linalg.norm(a, axis=1, keepdims=True))


def icon_patches(rng):
    samples, labels, seen = [], [], set()
    for path in sorted(p for p, _ in inputs() if p.parent.name == 'icons'):
        mask = Image.open(path).convert('RGBA').getchannel('A')
        mask = mask.crop(mask.getbbox())
        key = hashlib.sha256(mask.tobytes()).digest()
        if key in seen:
            continue
        seen.add(key)
        for _ in range(100):
            size = int(rng.integers(10, 16))
            canvas = Image.new('L', (13, 13))
            xy = (13 - size) // 2 + rng.integers(0, 2, 2)
            canvas.paste(mask.resize((size, size)), tuple(xy))
            samples.append(np.asarray(canvas) / 255 + rng.normal(0, .045, (13, 13)))
            labels.append(path.stem.split('-')[0] in ('close', 'clear'))
    return encode(samples), np.array(labels, dtype=np.float32)


def ui_patches(rng, paths):
    # Bright stroke centers are harder negatives than arbitrary blank patches.
    patches = []
    for path in paths:
        gray = np.asarray(Image.open(path).convert('L'), dtype=np.int16)
        y, x = np.where(gray[32:-32, 32:-32] - gray[32:-32, 20:-44] > 36)
        if not len(x):
            continue
        idx = rng.choice(len(x), min(500, len(x)), replace=False)
        delta = np.rint(rng.integers(14, 31, (len(idx), 1)) * np.arange(-6, 7) / 6).astype(int)
        patches.append(gray[y[idx, None, None] + 32 + delta[:, :, None], x[idx, None, None] + 32 + delta[:, None, :]])
    return np.concatenate(patches)


def render(rng, n, held_out=False):
    # Held-out crosses have rounded caps. Training covers a wider range of rotations.
    def param(a, b):
        return rng.uniform(a, b, (n, 1, 1)).astype('f')
    yy, xx = np.mgrid[-6:7, -6:7].astype('f')
    x, y = xx - param(-.55, .55), yy - param(-.55, .55)
    angle = param(-.10, .10) if held_out else param(-.135, .135)
    u, v = x + y * angle, y - x * angle
    if held_out:
        radius = param(5.0, 6.8)
        thick = param(.55, 1.65)
        edge = np.hypot(u, v) - radius * 1.414
    else:
        # Include short strokes, thin outlines and sub-pixel rotations without changing the old test set.
        radius = param(4.4, 7.1)
        thick = param(.38, 1.75)
        edge = np.maximum(abs(u), abs(v)) - radius
    cross = np.maximum(abs(abs(u) - abs(v)) - thick, edge)
    kind = np.arange(n) % 10
    distance = np.choose(kind[:, None, None], [cross, cross, cross, cross,
        np.minimum(abs(u), abs(v)) - thick, abs(u - v) - thick, abs(u + v) - thick,
        abs(np.hypot(u, v) - radius * .8) - thick, abs(abs(u) - v) - thick,
        np.maximum(cross, np.minimum(u, v))])
    image = np.clip(.5 - distance / param(.35, 1.5), 0, 1)
    image += param(-.02, .02) * xx + param(-.02, .02) * yy + rng.normal(0, .055, image.shape)
    if not held_out:
        image += rng.normal(0, 1, image.shape) * param(0, .065)
    return image, (kind < 4).astype('f')


def composite(rng, patches, held_out=False, low_contrast=False):
    # Match each UI patch with one symbol, with the same opacity range for both classes.
    n = len(patches)
    ink, labels = render(rng, n, held_out)
    background = patches * rng.uniform(.2 / 255, .58 / 255, (n, 1, 1)).astype('f')
    alpha = np.clip(ink, 0, 1) * rng.uniform(.40 if low_contrast else .65, 1, (n, 1, 1)).astype('f')
    return encode(background + alpha * (1 - background)), labels


def challenge(rng, n):
    # Distractors with a bright center: three-arm intersections, asterisks and skewed plus signs.
    yy, xx = np.mgrid[-6:7, -6:7].astype('f')
    x = xx - rng.uniform(-.5, .5, (n, 1, 1))
    y = yy - rng.uniform(-.5, .5, (n, 1, 1))
    angle = rng.uniform(-.16, .16, (n, 1, 1))
    u, v = x + y * angle, y - x * angle
    thickness = rng.uniform(.6, 1.6, (n, 1, 1))
    cross = abs(abs(u) - abs(v)) - thickness
    vertical = np.minimum(abs(u), abs(v)) - thickness * .7
    direction = rng.choice([-1, 1], (n, 2, 1, 1))
    cut = np.minimum(direction[:, 0] * u, direction[:, 1] * v) - .7
    pattern = np.choose((np.arange(n) % 3)[:, None, None], [np.maximum(cross, cut), np.minimum(cross, vertical), vertical])
    return encode(np.clip(.5 - pattern, 0, 1) + rng.normal(0, .05, pattern.shape))


def evaluation_cases():
    held, truth = render(np.random.default_rng(8403), 3000, True)
    unseen = ui_patches(np.random.default_rng(12071), [DATA / 'neg_shots' / (s + '.png') for s in UI.split()[12:]])
    overlay, labels = composite(np.random.default_rng(61049), unseen, True)
    hard = challenge(np.random.default_rng(24031), 1500)
    faint, faint_labels = composite(np.random.default_rng(78513), unseen, True, low_contrast=True)
    return [('rendered', encode(held), truth), ('unseen UI', encode(unseen), np.zeros(len(unseen))),
            ('intersections', hard, np.zeros(len(hard))), ('UI composites', overlay, labels),
            ('low contrast UI', faint, faint_labels)]


def evaluate(params, cases):
    w, b, v, c = params
    results = []
    for title, data, expected in cases:
        pred = np.maximum(0, data @ w + b) @ v + c >= 5
        counts = tuple(int(((expected == t) & (pred == p)).sum()) for t, p in [(1,1),(1,0),(0,1),(0,0)])
        print(title, 'tp fn fp tn', *counts)
        results.append(counts)
    return results


def read_model(path):
    raw = path.read_bytes()
    if raw[:4] != b'FC01' or len(raw) != 10952:
        raise ValueError(f'Unexpected FC01 model: {path}')
    weights = np.frombuffer(raw, dtype='>f4', offset=4).astype('f')
    return weights[:2704].reshape(169, 16), weights[2704:2720], weights[2720:2736], weights[2736:]


def train(output, baseline):
    with ThreadPoolExecutor(max_workers=5) as pool:
        list(pool.map(download, inputs()))
    rng = np.random.default_rng(98157)
    real, targets = icon_patches(rng)
    backgrounds = [DATA / 'neg_shots' / (s + '.png') for s in UI.split()[:12]]
    negative = ui_patches(rng, backgrounds)
    synth, labels = render(rng, 24000)
    hard = challenge(rng, 3000)
    overlay, overlay_labels = composite(np.random.default_rng(18431), negative)
    faint, faint_labels = composite(np.random.default_rng(61973), negative, low_contrast=True)
    # Sample additional bright intersections from training screens only.
    extra = ui_patches(np.random.default_rng(71063), backgrounds)
    x = np.concatenate([real, encode(negative), hard, encode(extra), encode(synth), overlay, faint])
    y = np.concatenate([targets, np.zeros(len(negative) + len(hard) + len(extra), dtype='f'), labels, overlay_labels, faint_labels])
    print('train patches: icons', len(real), 'UI', len(negative) + len(extra), 'intersections', len(hard),
          'rendered', len(synth), 'UI composites', len(overlay), 'low contrast', len(faint))
    # One hidden ReLU layer, binary cross entropy, mini-batch SGD with momentum.
    w = rng.normal(0, .1, (169, 16)).astype('f')
    b = np.zeros(16, dtype='f')
    v = rng.normal(0, .2, 16).astype('f')
    c = np.zeros(1, dtype='f')
    params = [w, b, v, c]
    velocity = [np.zeros_like(p) for p in params]
    for epoch in range(48):
        order = rng.permutation(len(x))
        for start in range(0, len(order), 128):
            idx = order[start:start+128]
            a = x[idx]
            h = np.maximum(0, a @ w + b)
            delta = (1 / (1 + np.exp(np.clip(-(h @ v + c), -50, 50))) - y[idx]) / len(idx)
            dh = delta[:, None] * v * (h > 0)
            gradients = [a.T @ dh, dh.sum(0), h.T @ delta, delta.sum()]
            for p, m, g in zip(params, velocity, gradients):
                m *= .9
                m += g
                p -= (.07 if epoch < 32 else .015) * m
    if not all(np.isfinite(p).all() for p in params):
        raise ValueError('Non-finite model weights')
    print('candidate')
    cases = evaluation_cases()
    new = evaluate(params, cases)
    if baseline is not None:
        print('baseline', baseline)
        old = evaluate(read_model(baseline), cases)
        if any(a[0] < b[0] or a[2] > b[2] for a, b in zip(new, old)):
            raise ValueError('Candidate lost recall or added false positives')
    output.parent.mkdir(parents=True, exist_ok=True)
    raw = b'FC01' + b''.join(p.astype('>f4').tobytes() for p in params)
    output.write_bytes(raw)
    print('model', len(raw), 'bytes', hashlib.sha256(raw).hexdigest())


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, default=DATA / 'candidate.bin',
                        help='Write a candidate for CloseBenchmark before replacing the app model')
    parser.add_argument('--baseline', type=Path, default=MODEL if MODEL.exists() else None)
    args = parser.parse_args()
    train(args.output, args.baseline)
