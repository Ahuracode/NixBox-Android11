#!/usr/bin/env python3
# Stands in for the app: gives the X driver buffers, sends touches and keys, saves what is shown as a PPM.
import socket, os, struct, mmap, sys, time, select
path, w, h, out, secs = sys.argv[1], int(sys.argv[2]), int(sys.argv[3]), sys.argv[4], float(sys.argv[5])
try: os.unlink(path)
except FileNotFoundError: pass
s = socket.socket(socket.AF_UNIX); s.bind(path); os.chmod(path, 0o777); s.listen(1); s.settimeout(40); c, _ = s.accept()
M = struct.Struct('<I5iq'); size = w * h * 4; fds = [os.memfd_create('b') for _ in range(3)]; maps = []
for f in fds: os.ftruncate(f, size); maps.append(mmap.mmap(f, size))
send = lambda t, a=0, b=0, cc=0, d=0, e=0: c.sendall(M.pack(t, a, b, cc, d, e, 0))
socket.send_fds(c, [M.pack(1, w, h, w * 4, 3, 60000, 0)], fds)
t0 = time.time(); shown = 0; last = None; busy = None; buf = b''; did = False
while time.time() - t0 < secs:
    if select.select([c], [], [], 0.05)[0]:
        d = c.recv(4096)
        if not d: print('X closed'); break
        buf += d
        while len(buf) >= M.size:
            m = M.unpack(buf[:M.size]); buf = buf[M.size:]; shown += 1; last = m[1]
            if busy is not None: send(8, busy)
            busy = last
    if not did and time.time() - t0 > secs * 0.6:
        did = True; send(2, 0, 0, w // 2, h // 2); send(2, 1, 0, w // 2 + 40, h // 2); send(2, 2, 0, w // 2 + 40, h // 2); send(3, 100, 200); send(5, 1, 1); send(5, 1, 0); send(7, 30, 1); send(7, 30, 0)
print('frames', shown)
if last is not None:
    b = bytes(maps[last]); rgb = bytearray(w * h * 3); rgb[0::3] = b[0::4]; rgb[1::3] = b[1::4]; rgb[2::3] = b[2::4]; print("opaque", set(b[3::4]) == {255}); open(out, 'wb').write(b'P6 %d %d 255\n' % (w, h) + rgb)
