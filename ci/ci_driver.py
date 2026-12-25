import json, socket, time, os, base64, urllib.request

REPO = os.environ['GITHUB_REPOSITORY']
ISSUE = os.environ['ISSUE_NUM']
TOK = open('agentctl.token').read().strip()
PW = os.environ['MCPW']
MINUTES = int(os.environ.get('STAY_MINUTES', '10'))
MAXJ = int(os.environ.get('MAX_JOINS', '3'))
GH = os.environ.get('GH_TOKEN', '')
START_ISO = time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime())
last_chat = ''

def log(m):
    print(time.strftime('%H:%M:%S'), m, flush=True)

def cmd(c, to=8):
    s = socket.create_connection(('127.0.0.1', 4242), timeout=to)
    s.sendall(('auth ' + TOK + '\n').encode()); time.sleep(0.12)
    try: s.recv(4096)
    except Exception: pass
    s.sendall((json.dumps(c) + '\n').encode())
    try: r = s.recv(65536).decode()
    except Exception: r = ''
    s.close()
    try: return json.loads(r)
    except Exception: return r

def typechat(text, kdelay=0.08):
    cmd({'cmd': 'key', 'key': 't'}); time.sleep(0.25)
    for ch in text:
        cmd({'cmd': 'key', 'key': ch}); time.sleep(kdelay)
    cmd({'cmd': 'key', 'key': 'return'})

def register_fill(tag):
    log(tag + ' register fill (gui)')
    cmd({'cmd': 'mouse', 'x': 640, 'y': 430, 'button': 0}); time.sleep(0.25)
    for ch in PW: cmd({'cmd': 'key', 'key': ch}); time.sleep(0.06)
    cmd({'cmd': 'key', 'key': 'tab'}); time.sleep(0.15)
    for ch in PW: cmd({'cmd': 'key', 'key': ch}); time.sleep(0.06)
    cmd({'cmd': 'key', 'key': 'return'})
    log(tag + ' register fill sent')

def get_answer(n):
    url = 'https://api.github.com/repos/%s/issues/%s/comments?per_page=30' % (REPO, ISSUE)
    req = urllib.request.Request(url)
    if GH: req.add_header('Authorization', 'Bearer ' + GH)
    try:
        with urllib.request.urlopen(req, timeout=15) as f:
            arr = json.load(f)
    except Exception as e:
        log('apierr ' + repr(e)[:80]); return None
    for c in arr:
        body = (c.get('body') or '').strip()
        if body.startswith('ANSWER %d ' % n) and (c.get('created_at') or '') >= START_ISO:
            return body.split(' ', 2)[2].strip()[:12]
    return None

def poll():
    p = cmd({'cmd': 'player'}); st = cmd({'cmd': 'state'})
    return p, st.get('screen')

log('start relay issue=%s maxjoins=%d' % (ISSUE, MAXJ))
registered = False
joined = 0
for jn in range(1, MAXJ + 1):
    tag = 'j%d' % jn
    try:
        r = cmd({'cmd': 'connect', 'address': 'wss://eagler.carrot-craft.org'})
    except Exception as e:
        log(tag + ' connerr ' + repr(e)[:60]); time.sleep(3); continue
    log(tag + ' connect ' + str(r)[:80])
    t = time.time(); inw = False
    while time.time() - t < 60:
        try:
            p, scr = poll()
        except Exception as e:
            log(tag + ' pollerr ' + repr(e)[:40]); time.sleep(1); continue
        if scr and 'Disconnected' in str(scr): break
        if not scr and p.get('inWorld'): inw = True; break
        time.sleep(0.6)
    if not inw:
        log(tag + ' never in world'); continue
    joined = jn
    log(tag + ' IN_WORLD')
    answered = False; t = time.time(); lastlen = -1
    while time.time() - t < 110:
        sp = 'shots/cap_%d.png' % jn
        try: cmd({'cmd': 'shot', 'path': sp})
        except Exception: pass
        try: data = open('run/' + sp, 'rb').read()
        except Exception: data = b''
        if data and len(data) != lastlen:
            lastlen = len(data)
            print('CAPB64 %d %s' % (jn, base64.b64encode(data).decode()), flush=True)
            log('shot %s %d bytes' % (sp, len(data)))
        ans = get_answer(jn)
        if ans:
            log(tag + ' answer ' + ans); typechat(ans); log(tag + ' typed'); answered = True; break
        try:
            p, scr = poll()
        except Exception:
            scr = None
        if scr and 'Disconnected' in str(scr): log(tag + ' dropped pre-answer'); break
        if scr: register_fill(tag); answered = True; break
        time.sleep(2)
    if not answered:
        log(tag + ' no answer'); continue
    time.sleep(0.6)
    typechat('/register %s %s' % (PW, PW))
    log(tag + ' /register sent %.0fs post-answer' % (time.time() - t))
    end = time.time() + MINUTES * 60
    reg = False
    while time.time() < end:
        try:
            p, scr = poll()
        except Exception as e:
            log('monerr ' + repr(e)[:40]); time.sleep(2); continue
        ch = str(p.get('chat') or '')
        if ch and ch != last_chat:
            log('chat ' + ch[-200:]); last_chat = ch
        if scr and 'Disconnected' in str(scr):
            log(tag + ' DROPPED'); break
        if not scr: reg = True
        time.sleep(5)
    registered = reg
    log(tag + ' END reg=%s' % reg)
    if reg: break

print('CIJOIN RESULT joins=%d registered=%s' % (joined, registered), flush=True)
open('driver_result.txt', 'w').write('joins=%d registered=%s' % (joined, registered))
