#!/usr/bin/env python3
"""Walks the player of a spawn.co game around in the phone's Chromium and reads the game's own fps counter five times a second.
game.py URL-PART [SECONDS per scene]    needs: adb forward tcp:9333 tcp:9333
TARGET=30|40|60|120 also sets the game's target frame rate, and shows the size the game really draws: it draws fewer pixels to
reach the target, so two browsers compare only where that size is the same. SCALE=1 with TARGET=30 leaves it no reason to.
(Do not hook the game's worker from the debugger: it stalls, and Chromium then keeps WebGPU from the site.)"""
import json, os, sys, time, urllib.request, websocket
part, secs = sys.argv[1], float(sys.argv[2]) if len(sys.argv) > 2 else 6
P = os.environ.get('PORT', '9333')      # 9334, forwarded to localabstract:chrome_devtools_remote…, measures Chrome of Android the same way
t = next(t for t in json.load(urllib.request.urlopen(f'http://127.0.0.1:{P}/json/list')) if t['type'] == 'page' and part in t['url'])
w = websocket.create_connection(t['webSocketDebuggerUrl'], timeout=20, suppress_origin=True); n = 0
def page(m, **p):
    global n; n += 1; w.send(json.dumps({'id': n, 'method': m, 'params': p}))
    while True:
        r = json.loads(w.recv())
        if r.get('id') == n: return r.get('result', {})
def tell(m, **p):      # does not wait: an answer to a mouse move comes only with a later frame
    global n; n += 1; w.send(json.dumps({'id': n, 'method': m, 'params': p}))
def js(e): return page('Runtime.evaluate', expression=e, returnByValue=True).get('result', {}).get('value')
def fps(): return js(r'+((document.body.innerText.match(/(\d+)\s*fps/)||[])[1]||0)')
def picture(): return js(r"""(()=>{let f='?',walk=r=>{for(let e of r.querySelectorAll('*')){if(e.shadowRoot)walk(e.shadowRoot);try{if(e.contentDocument)walk(e.contentDocument)}catch(x){}
if(!e.childElementCount){let m=e.textContent.match(/^(\d+×\d+) of the glass's (\d+×\d+)|^the whole.*?(\d+×\d+)/);if(m)f=m[3]||m[1]+' of '+m[2]}}};walk(document);return f})()""")
def press(t, only=True):      # clicks the visible button of this name; a switch only when it is off
    return js("""(()=>{let v=[...document.querySelectorAll('button,[role=button],[role=switch],[role=option],[role=menuitemradio],[role=radio],a')].filter(e=>e.getClientRects().length&&[e.innerText,e.ariaLabel].some(x=>(x||'').trim().toLowerCase().startsWith('%s')))[0];
if(!v)return '';let on=(v.ariaChecked||v.ariaPressed)=='true';if(%s&&!(on&&v.role=='switch'))v.click();return (v.ariaLabel||v.innerText).trim().replace(/\\n/g,' ')+(on?' (on)':'')})()""" % (t, 'true' if only else 'false')) or ''
def close():      # the menu; it covers the game
    for i in range(6):
        if not any(press(t, False) for t in ('edit character', 'target frame rate', 'sound', 'screen')): return
        press('close') or press('menu'); time.sleep(1.5)
    print('the menu is still open')
def settings(target):
    for t in ('screen', 'settings', 'menu', 'home and you'):      # the deepest page that is open, then down from there
        if press(t, False): break
    for t in ('home and you' if t == 'home and you' else 'menu', 'settings', 'screen')[{'screen': 2, 'settings': 1}.get(t, 0):]:
        if not press('target frame rate', False): press(t); time.sleep(1.8)
    if not press(target): press('target frame rate'); time.sleep(1); press(target)
    m = os.environ.get('MAX')      # the maximum frame rate, by its name in the menu
    if m: time.sleep(1); press('maximum frame rate'); time.sleep(1); press(m)
    time.sleep(1); print(press('target frame rate', False), '|', press('maximum frame rate', False), '|', press('engine stats')); time.sleep(1); close()
VK = {'w': 87, 'a': 65, 's': 83, 'd': 68}
def key(k, down): tell('Input.dispatchKeyEvent', type='keyDown' if down else 'keyUp', key=k, code='Key' + k.upper(), windowsVirtualKeyCode=VK[k])
W, H = js('innerWidth'), js('innerHeight')
def mouse(k, x, **p): tell('Input.dispatchMouseEvent', type='mouse' + k, x=x, y=H * .55, button='left', **p)
def turn(dx, n=10):      # right of the statistics
    X = W * .81; dx *= .45
    mouse("Pressed", X, buttons=1, clickCount=1)
    for i in range(n): mouse("Moved", X + dx * i / n, buttons=1); time.sleep(.03)
    mouse("Released", X + dx, clickCount=1)
def drawn(): return js(r"""(()=>{let f=0,walk=r=>{for(let e of r.querySelectorAll('*')){if(e.shadowRoot)walk(e.shadowRoot);try{if(e.contentDocument)walk(e.contentDocument)}catch(x){}
if(!e.childElementCount){let m=e.textContent.match(/^(\d+) game frames/);if(m)f=+m[1]}}};walk(document);return f})()""") or 0      # steps of the game; its fps also counts pictures drawn between them
def scene(name, keys='', dx=0):
    for k in keys: key(k, 1)
    v = []; g = []; size = set(); t = time.time()
    while time.time() - t < secs:
        turn(dx) if dx else time.sleep(.2)
        v.append(fps()); P2 and (size.add(picture()), g.append(drawn()))
    for k in keys: key(k, 0)
    v = v[1:] or v; print(f'{name:20} fps: average {sum(v) / len(v):5.1f}   lowest {min(v):3}   highest {max(v):3}   below 60: {sum(x < 60 for x in v) * 100 // len(v)}%', *([f'game frames {sum(g) / len(g):.1f}'] if g else []), *sorted(size), flush=True)
page('Page.bringToFront')
VW, VH = map(int, os.environ.get('VIEW', '0x0').split('x'))      # VIEW=540x450 with SCALE=2: the same page size in both browsers
if os.environ.get('SCALE'): page('Emulation.setDeviceMetricsOverride', width=VW, height=VH, deviceScaleFactor=float(os.environ['SCALE']), mobile=False); time.sleep(3); W, H = js('innerWidth'), js('innerHeight')
for k in ('keyDown', 'keyUp'): tell('Input.dispatchKeyEvent', type=k, key='Enter', code='Enter', windowsVirtualKeyCode=13, **({'text': '\r'} if k == 'keyDown' else {}))      # OK of the first message
print(f"window {W}x{H} at {js('devicePixelRatio')}"); time.sleep(1)
P2 = os.environ.get('TARGET')
if P2: settings(P2); time.sleep(5)
scene('standing'); scene('forward', 'w'); scene('looking around', '', W * .3); scene('back, turning', 's', -W * .3); scene('left', 'a'); scene('right', 'd'); scene('forward, turning', 'w', W * .2)
