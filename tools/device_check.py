#!/usr/bin/env python3
"""Checks both apps on one Android emulator over real UDP. Byte layouts: protocol/PROTOCOL.md.

  device_check.py tv <tv.apk>        this script is the phone, the TV app runs on the emulator
  device_check.py phone <phone.apk>  this script is the TV, the phone app runs on the emulator
"""
import base64, re, socket, struct, subprocess, sys, threading, time
WHO, APK = sys.argv[1], sys.argv[2]
PKG = 'app.couchbox.' + WHO
fails = []; shots = 0
def adb(*a, raw=False):
    r = subprocess.run(['adb', *a], capture_output=True); return r.stdout if raw else (r.stdout + r.stderr).decode(errors='replace')
def check(name, ok, detail=''):
    print(('PASS ' if ok else 'FAIL ') + f'[{WHO}] {name} {detail}', flush=True)
    if not ok: fails.append(name)
def shot(name):
    global shots; shots += 1; open('s.png', 'wb').write(adb('exec-out', 'screencap', '-p', raw=True))
    subprocess.run('convert s.png -resize 480x480 -quality 60 s.jpg', shell=True)
    print('SHOT', f'{WHO}{shots}_{name}', base64.b64encode(open('s.jpg', 'rb').read()).decode(), flush=True)
def find(pat):
    adb('shell', 'uiautomator', 'dump', '/sdcard/u.xml')
    for m in re.finditer(r'<node [^>]*>', adb('shell', 'cat', '/sdcard/u.xml')):
        t = re.search(r' text="([^"]*)"', m[0]); b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', m[0])
        if t and b and re.fullmatch(pat, t[1], re.I): x1, y1, x2, y2 = map(int, b.groups()); return (x1 + x2) // 2, (y1 + y2) // 2
def tap(pat, wait=25):
    end = time.time() + wait
    while time.time() < end:
        p = find(pat)
        if p: adb('shell', 'input', 'tap', *map(str, p)); return True
        time.sleep(.5)
    shot('missing_' + re.sub(r'\W', '', pat)); return False
def until(f, s):
    end = time.time() + s
    while time.time() < end:
        if f(): return True
        time.sleep(.1)
    return False
def pkt(t, slot, seq, body=b''): return struct.pack('<BBBBI', 1, t, slot, 0, seq) + body
sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM); sock.settimeout(.2); seq = 0
adb('shell', 'settings', 'put', 'global', 'hide_error_dialogs', '1'); print(adb('install', '-r', APK).strip()); adb('logcat', '-c')

if WHO == 'tv':
    adb('shell', 'am', 'start', '-n', PKG + '/.TvActivity'); time.sleep(8)
    code = int(re.search(r'name="room_code" value="(\d+)"', adb('shell', 'run-as', PKG, 'cat', 'shared_prefs/couchbox.xml'))[1])
    print(adb('emu', 'redir', 'add', 'udp:47800:47800').strip())
    TV = ('127.0.0.1', 47800); states = []; pings = []; joined = [0]
    def rx():
        while True:
            try: d, _ = sock.recvfrom(2048)
            except OSError: continue
            if d[1] == 2: joined[0] = 1
            if d[1] == 0x31: states.append((time.time(), d[8]))
            if d[1] == 0x40: pings.append(d); send(0x41, d[8:12])
    lock = threading.Lock()
    def send(t, body=b''):
        global seq
        with lock: seq += 1; sock.sendto(pkt(t, 0, seq, body), TV)
    def hello(): send(1, struct.pack('<I', code) + b'Checker'.ljust(16, b'\0') + b'\0')
    def tilt():
        while True:
            if joined[0]: send(0x10, struct.pack('<4f3fI4f', .7071, 0, 0, .7071, 0, 0, 0, 0, 0, 0, 0, 0))
            time.sleep(1 / 30)
    hello(); threading.Thread(target=rx, daemon=True).start(); threading.Thread(target=tilt, daemon=True).start()
    until(lambda: joined[0] or hello() or time.sleep(.3), 15); check('phone joins', joined[0] == 1)
    n = len(states); time.sleep(5); check('STATE comes every second', len(states) - n >= 3, f'{len(states) - n} in 5 s'); check('PING comes', len(pings) >= 3, str(len(pings)))
    nonce = 0
    def launch(game):
        global nonce
        nonce += 1; t = time.time()
        for _ in range(4): send(0x11, bytes([game, nonce])); time.sleep(.08)
        return t
    for game, screen, name in ((2, 2, 'Gubbare'), (0, 0, 'home after Gubbare'), (1, 1, 'Marble Maze'), (0, 0, 'home after Maze'), (3, 3, 'Ludo'), (0, 0, 'home after Ludo')):
        t = launch(game); ok = until(lambda: any(s == screen and at > t for at, s in states), 6)
        check(f'phone hears about {name}', ok, f'{next((at - t for at, s in states if s == screen and at > t), -1):.2f} s'); time.sleep(3)
        if game: shot(name.replace(' ', ''))
else:
    adb('shell', 'am', 'start', '-n', PKG + '/.MainActivity'); time.sleep(6); adb('shell', 'am', 'force-stop', PKG)
    xml = '<?xml version="1.0" encoding="utf-8" standalone="yes" ?><map><string name="ip">10.0.2.2</string><string name="code">1234</string></map>'
    subprocess.run(['adb', 'shell', f"run-as {PKG} sh -c 'mkdir -p shared_prefs; cat > shared_prefs/couchbox.xml'"], input=xml.encode())
    sock.bind(('0.0.0.0', 47800)); screen = 0; phone = None; launches = []; nonces = set()
    def out(t, body=b''):
        global seq
        if phone: seq += 1; sock.sendto(pkt(t, 0, seq, body), phone)
    def state(): out(0x31, bytes([screen]) + struct.pack('<I', 0))
    def show(n):
        global screen; screen = n; state()
    def rx():
        global phone
        while True:
            try: d, a = sock.recvfrom(2048)
            except OSError: continue
            if d[1] == 1:
                phone = a
                if struct.unpack('<I', d[8:12])[0] == 1234: out(2, b'\0\0'); state()
                else: out(5, b'\1')
            elif d[1] == 0x40: out(0x41, d[8:12])
            elif d[1] == 0x11 and d[9] not in nonces: nonces.add(d[9]); launches.append(d[8])
    def beat():
        while True: time.sleep(1); state()
    threading.Thread(target=rx, daemon=True).start(); threading.Thread(target=beat, daemon=True).start()
    adb('shell', 'am', 'start', '-n', PKG + '/.MainActivity'); time.sleep(5)
    def wide(): return re.search(r'mCurrentRotation=ROTATION_(90|270)', adb('shell', 'dumpsys', 'window', 'displays')) is not None
    check('Magic Remote opens', tap('Magic Remote')); check('it joins the games by itself', until(lambda: phone, 8)); time.sleep(2); shot('magic')
    show(2); check('Gubbare turns the remote into its controller, sideways', until(wide, 6)); time.sleep(1); check('Home button is there', find('Home') is not None); shot('gubbare')
    adb('shell', 'input', 'keyevent', 'BACK'); check('back gesture tells the TV', until(lambda: launches == [0], 4), str(launches)); time.sleep(1.2)
    check('and leaves even before the TV answers', until(lambda: not wide(), 5)); show(0); time.sleep(2); shot('after_back')
    show(2); check('second game opens the controller again', until(wide, 6)); time.sleep(1)
    check('Home, then Game band karo', tap('Home') and (shot('asking') or tap('Game band karo', 4))); check('TV is told', until(lambda: launches == [0, 0], 4), str(launches)); show(0); time.sleep(2)
    check('upright again', not wide()); show(1); check('Marble Maze too', until(wide, 6)); time.sleep(1); shot('maze'); show(0); check('TV remote ends the game: phone leaves too', until(lambda: not wide(), 6)); time.sleep(1); shot('end')
print('crashes:', adb('logcat', '-d', '-b', 'crash')[-1500:])
print('RESULT', WHO, 'PASSED' if not fails else 'FAILED ' + '; '.join(fails)); sys.exit(1 if fails else 0)
