#!/usr/bin/env python3
"""Counts the pictures without a pointer while a program draws beneath it. No phone needed: the real Xorg and driver, and this script in place of the app.
usage: pointer.py DIR SECONDS   DIR/display is the driver's socket, DIR/x the folder of X's sockets (see pointer.sh). AWAY=1 draws elsewhere: the control, no pointer may be missing"""
import mmap, os, select, socket, struct, sys, time
D, SEC = sys.argv[1], float(sys.argv[2]); AWAY = bool(os.environ.get('AWAY')); W, H, N = 640, 480, 4; MSG = struct.Struct('<I5i q'); assert MSG.size == 32
srv = socket.socket(socket.AF_UNIX); srv.bind(D + '/display'); os.chmod(D + '/display', 0o777); srv.listen(1); srv.settimeout(40); app, _ = srv.accept()
fds = [os.memfd_create('b%d' % i) for i in range(N)]
for f in fds: os.ftruncate(f, W * H * 4)
bufs = [mmap.mmap(f, W * H * 4) for f in fds]
socket.send_fds(app, [MSG.pack(1, W, H, W * 4, N, 120000, 0)], fds)
for i in range(400):
    x = socket.socket(socket.AF_UNIX)
    try: x.connect(D + '/x/X0'); break
    except OSError: x.close(); time.sleep(.1)
def get(n):
    b = b''
    while len(b) < n: b += x.recv(n - len(b))
    return b
x.sendall(struct.pack('<BxHHHHxx', 0x6c, 11, 0, 0, 0)); ok, n = struct.unpack('<BxxxxxH', get(8)); s = get(n * 4); assert ok == 1, s
base, = struct.unpack_from('<I', s, 4); vend, = struct.unpack_from('<H', s, 16); root, = struct.unpack_from('<I', s, 32 + (vend + 3 & ~3) + 8 * s[21])
def req(op, d, body): return struct.pack('<BBH', op, d, 1 + len(body) // 4) + body
win, gc, pm, pg, cur, gp = (base + i for i in range(1, 7)); C = 32
def color(v): return req(56, 0, struct.pack('<III', gc, 4, v))
def fill(d, g, a, b, w, h): return req(70, 0, struct.pack('<IIhhHH', d, g, a, b, w, h))
x.sendall(req(1, 0, struct.pack('<IIhhHHHHIII', win, root, 0, 0, W, H, 0, 1, 0, 0x802, 0) + struct.pack('<I', 1)[:4]) +          # window without a manager
    req(55, 0, struct.pack('<III', gc, win, 0)) + req(53, 1, struct.pack('<IIHH', pm, root, C, C)) + req(55, 0, struct.pack('<IIII', gp, pm, 4, 1)) +
    fill(pm, gp, 0, 0, C, C) + req(93, 0, struct.pack('<III6HHH', cur, pm, pm, 65535, 65535, 65535, 0, 0, 0, C // 2, C // 2)) +      # a white square, its middle is the point
    req(2, 0, struct.pack('<III', win, 0x4000, cur)) + req(8, 0, struct.pack('<I', win)))
end = time.time() + SEC; start = end - SEC + 1; shows = without = trails = k = moves = 0; at = (100, 100); sent = [(0, at)]; app.sendall(MSG.pack(3, *at, 0, 0, 0, 0)); part = b''; nextmove = nextdraw = 0; x.setblocking(False); app.setblocking(False)
white = b'\xff' * 4
def px(b, p): o = (p[1] * W + p[0]) * 4; return b[o:o + 4]
while (t := time.time()) < end:
    if t > nextdraw: k += 1; nextdraw = t + .0007; x.send(color(0x600000 if k & 1 else 0x000060) + fill(win, gc, *((400, 0, 240, 480) if AWAY else (0, 0, 400, 400))))
    if t > nextmove: moves += 1; nextmove = t + .25; at = (60 + moves * 37 % 300, 60 + moves * 53 % 300); app.sendall(MSG.pack(3, *at, 0, 0, 0, 0)); sent = (sent + [(t, at)])[-2:]
    select.select([app, x], [], [], .0005)
    try:
        while x.recv(65536): pass
    except BlockingIOError: pass
    try: part += app.recv(65536)
    except BlockingIOError: pass
    while len(part) >= 32:
        m = MSG.unpack(part[:32]); part = part[32:]
        if m[0] != 32: continue
        b = bufs[m[1]]; seen = [p for _, p in sent if px(b, p) == white]
        if t > start and t - sent[-1][0] > .1:                                          # the pointer has been still long enough to be where it should
            shows += 1; without += sent[-1][1] not in [p for p in seen]; trails += len(set(seen)) > 1
        app.sendall(MSG.pack(8, m[1], 0, 0, 0, 0, 0))
print(f'{shows} pictures, {without} without the pointer, {trails} with a second one'); sys.exit(not shows > 100 or without > 0 or trails > 0)
