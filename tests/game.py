#!/usr/bin/env python3
"""Walks the player of a spawn.co game around in the phone's Chromium and reads the game's own fps counter five times a second.
game.py URL-PART [SECONDS per scene]    needs: adb forward tcp:9333 tcp:9333
(Do not hook the game's worker from the debugger: it stalls, and Chromium then keeps WebGPU from the site.)"""
import json, sys, time, urllib.request, websocket
part, secs = sys.argv[1], float(sys.argv[2]) if len(sys.argv) > 2 else 6
t = next(t for t in json.load(urllib.request.urlopen('http://127.0.0.1:9333/json/list')) if t['type'] == 'page' and part in t['url'])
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
VK = {'w': 87, 'a': 65, 's': 83, 'd': 68}
def key(k, down): tell('Input.dispatchKeyEvent', type='keyDown' if down else 'keyUp', key=k, code='Key' + k.upper(), windowsVirtualKeyCode=VK[k])
W, H = js('innerWidth'), js('innerHeight')
def mouse(k, x, **p): tell('Input.dispatchMouseEvent', type='mouse' + k, x=x, y=H * .55, button='left', **p)
def turn(dx, n=10):
    mouse('Pressed', W * .5, buttons=1, clickCount=1)
    for i in range(n): mouse('Moved', W * .5 + dx * i / n, buttons=1); time.sleep(.03)
    mouse('Released', W * .5 + dx, clickCount=1)
def scene(name, keys='', dx=0):
    for k in keys: key(k, 1)
    v = []; t = time.time()
    while time.time() - t < secs:
        turn(dx) if dx else time.sleep(.2)
        v.append(fps())
    for k in keys: key(k, 0)
    v = v[1:] or v; print(f'{name:20} fps: average {sum(v) / len(v):5.1f}   lowest {min(v):3}   highest {max(v):3}   below 60: {sum(x < 60 for x in v) * 100 // len(v)}%', flush=True)
page('Page.bringToFront')
for k in ('keyDown', 'keyUp'): tell('Input.dispatchKeyEvent', type=k, key='Enter', code='Enter', windowsVirtualKeyCode=13, **({'text': '\r'} if k == 'keyDown' else {}))      # OK of the first message
print(f'window {W}x{H}'); time.sleep(1)
scene('standing'); scene('forward', 'w'); scene('looking around', '', W * .3); scene('back, turning', 's', -W * .3); scene('left', 'a'); scene('right', 'd'); scene('forward, turning', 'w', W * .2)
