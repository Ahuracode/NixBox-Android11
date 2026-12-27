#!/usr/bin/env python3
"""Runs JavaScript in the phone's Chromium (started with --remote-debugging-port=9333; adb forward tcp:9333 tcp:9333).
cdp.py URL-PART JS   in an open page;   cdp.py -n URL SECONDS JS   in a new one, which is closed again"""
import json, sys, time, urllib.request, websocket
B = 'http://127.0.0.1:9333/json'
def get(p, m='GET'): return json.load(urllib.request.urlopen(urllib.request.Request(B + p, method=m), timeout=10))
def run(t, js):
    w = websocket.create_connection(t['webSocketDebuggerUrl'], timeout=40, suppress_origin=True)
    w.send(json.dumps({'id': 1, 'method': 'Runtime.evaluate', 'params': {'expression': js, 'awaitPromise': True, 'returnByValue': True, 'userGesture': True}}))
    while True:
        r = json.loads(w.recv())
        if r.get('id') == 1: r = r['result']; w.close(); return r.get('exceptionDetails', {}).get('exception', {}).get('description') or r['result'].get('value')
if sys.argv[1] == '-n':
    t = get('/new?' + sys.argv[2], 'PUT'); time.sleep(float(sys.argv[3])); print(run(t, sys.argv[4])); urllib.request.urlopen(B + '/close/' + t['id'], timeout=10)
else: print(run(next(t for t in get('/list') if sys.argv[1] in t['url'] and 'webSocketDebuggerUrl' in t), sys.argv[2]))
