#!/usr/bin/env python3
"""Nexus OS V0.1: local-only, read-only UI prototype and capability probe."""
import argparse, json, os, platform, shutil, subprocess, sys, time
from pathlib import Path
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlsplit

ROOT = Path.home() / 'nexus-lab-v01'
DOCS = {
'AGENTS.md': '''# Nexus engineering rules
- Preserve original Termux, installed packages, settings, and unrelated projects.
- Work only in this workspace; no live trading, credential access, or automatic installation.
- Separate Forge development, stable runtime, and independently protected Guardian/Recovery.
- Do not claim directory separation or PRoot provides a security sandbox.
- No arbitrary shell endpoint. No remote listener. No secrets in logs or source.
- Require tests, review and rollback for releases; Android APK updates require Android's installation flow.
- Keep Arabic/English, touch-first layout and customizable glass design.
''',
'ARCHITECTURE.md': '''# Nexus OS V0.1
Prototype: Python standard-library loopback server and responsive HTML/CSS UI.
Target: separate Android APK/runtime, ARM64 initially; package ID provisional: com.nexus.runtime.
Forge runs outside stable runtime; Guardian/Recovery must eventually have distinct Android UIDs and authenticated narrow IPC. No such isolation is implemented in V0.1.
Codex adapter: probe CLI and app-server help first, then verify stdio protocol handshake, official auth, sandbox behavior and a scoped test task. Do not reuse credentials automatically.
Termux fork: rebuild matching bootstrap and required package dependencies for new app prefix, keep original untouched. Verify APK signatures, distinct package identity and no shared UID. Retain upstream license notices.
''',
'ROADMAP.md': '''# Roadmap
1. V0.1: read-only environment probe and local UI prototype.
2. Verify Codex app-server handshake, official login, permissions and task in disposable workspace.
3. Produce separate APK and minimal compatible runtime; test coexistence with original Termux.
4. Implement app registry, scripts and skills with reviewed permissions; terminal with scoped access.
5. Independent Forge, Guardian, Supervisor and Recovery; signed releases and rollback-compatible data migrations.
6. Device acceptance tests, performance and lifecycle tests; no automatic promotion until validated.
''',
'MEMORY.md': '''# Project decisions
Mobile-first glass UI, lavender palette, Arabic and English. No root. Original Termux remains untouched apart from the explicitly created project directory. Local execution; cloud Codex requires connectivity and available account limits. V0.1 is not an APK and is not a security boundary.
'''}

def probe_cmd(args):
    try:
        p = subprocess.run(args, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, timeout=8, cwd=str(ROOT))
        return {'ok': p.returncode == 0, 'exit': p.returncode, 'version': (p.stdout.splitlines() or [''])[0][:100] if args[-1]=='--version' and p.returncode==0 else ''}
    except (OSError, subprocess.TimeoutExpired) as e:
        return {'ok': False, 'error': type(e).__name__}

def metrics():
    total = available = None
    try:
        vals = dict((x.split(':',1)[0], int(x.split(':',1)[1].split()[0])) for x in Path('/proc/meminfo').read_text().splitlines() if x.startswith(('MemTotal:', 'MemAvailable:')))
        total = vals.get('MemTotal'); available = vals.get('MemAvailable')
    except (OSError, ValueError): pass
    disk = shutil.disk_usage(ROOT)
    return {'arch': platform.machine(), 'ram_pct': round(100*(1-available/total)) if total and available is not None else None, 'free_gib': round(disk.free/2**30,1), 'python': platform.python_version()}

def probe():
    tools = {x: bool(shutil.which(x)) for x in ('python','node','npm','git','codex','proot-distro')}
    android = None
    if shutil.which('getprop'):
        try: android = subprocess.check_output(['getprop','ro.build.version.release'], text=True, timeout=3).strip()
        except (OSError, subprocess.SubprocessError): pass
    return {'android':android, 'tools':tools, 'codex_cli':probe_cmd(['codex','--version']) if tools['codex'] else {'ok':False}, 'app_server_help':probe_cmd(['codex','app-server','--help']) if tools['codex'] else {'ok':False}, **metrics()}

HTML = r'''<!doctype html><html lang="ar" dir="rtl"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Nexus OS</title><style>
:root{--accent:#8170bd;--ink:#26243b;--muted:#625e79;--glass:rgba(255,255,255,.64)}*{box-sizing:border-box}body{margin:0;color:var(--ink);font-family:system-ui,sans-serif;background:radial-gradient(ellipse at 8% 5%,#b9afe5,transparent 55%),radial-gradient(ellipse at 90% 55%,#c3c6ef,transparent 60%),#e9e5f3;min-height:100dvh}main{max-width:520px;margin:auto;padding:18px 18px 105px}header{display:flex;align-items:center;justify-content:space-between;gap:12px}h1{font-size:24px;margin:8px 0 0;direction:ltr;text-align:right}h2{font-size:16px;margin:0 0 10px}p{line-height:1.6;margin:7px 0}small,.muted{color:var(--muted);font-size:12px}.glass{background:var(--glass);border:1px solid #ffffffa0;border-radius:22px;padding:16px;box-shadow:0 8px 28px #50447b12;backdrop-filter:blur(12px);margin-top:14px}.clock{font-size:48px;font-weight:300;letter-spacing:-2px;direction:ltr;text-align:right;margin:10px 0 0}.row{display:flex;gap:12px;align-items:center;justify-content:space-between}.grid{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:12px;margin:16px 0}.app{background:none;border:0;color:inherit;font:inherit;padding:0;min-width:0;font-size:12px;display:flex;flex-direction:column;align-items:center;gap:5px;cursor:pointer}.tile{width:56px;height:56px;display:grid;place-items:center;border-radius:18px;background:linear-gradient(145deg,#ffffffd9,#b3a6dc95);border:1px solid #fff9;box-shadow:0 4px 12px #63568d20;font-size:25px;color:#57478f}.dock{position:fixed;bottom:12px;left:50%;transform:translateX(-50%);width:min(94%,500px);display:flex;justify-content:space-around;padding:10px 5px;background:#f8f5ffed;border:1px solid white;border-radius:24px;box-shadow:0 8px 35px #4e467440;z-index:2}.dock button{border:0;background:none;color:var(--ink);min-width:52px;min-height:52px;font-size:12px;cursor:pointer}.dock b{font-size:22px;display:block;color:var(--accent)}button.action{background:var(--accent);border:0;border-radius:14px;padding:12px 16px;color:white;font:inherit;cursor:pointer;min-height:44px}progress{width:100%;accent-color:var(--accent)}.tag{border-radius:30px;padding:5px 9px;background:#eee9fc;font-size:11px;color:#5d4d9c}#page{display:none}body.dark{--ink:#eeeafc;--muted:#c2bdd8;--glass:#27283acc;background:#171827}.dark .dock{background:#292b40f5}.dark .tile{background:#454063;color:#f2edff}.dark .tag{background:#46405f;color:#e7ddff}button:focus-visible{outline:3px solid var(--accent);outline-offset:3px}a{color:inherit}li{margin:9px 0;line-height:1.5}
</style></head><body><main><header><div><h1>Nexus OS</h1><small>V0.1 · بيئة تجريبية محلية</small></div><span class="tag">Preview</span></header><section id="home"><div class="clock" id="clock">--:--</div><div class="muted" id="date"></div><div class="glass"><div class="row"><h2>Codex AI</h2><span class="tag" id="codex">فحص أولي</span></div><p>المساعد الذكي للنظام</p><small>ربط المحادثة وتنفيذ المهام غير مفعّل بعد.</small><p><button class="action" onclick="show('ai')">مركز الوكيل</button></p></div><div class="glass"><div class="row"><h2>حالة الجهاز</h2><small id="arch">—</small></div><div class="row"><span>الذاكرة (على مستوى الجهاز)</span><b id="ram">—</b></div><progress id="bar" max="100" value="0"></progress><div class="row"><small>مساحة متاحة</small><b id="disk">—</b></div></div><div class="grid" id="apps"></div><div class="glass"><div class="row"><h2>Nexus Forge</h2><span class="tag">التأسيس</span></div><p>محرك التطوير الخارجي — غير مفعّل بعد.</p><button class="action" onclick="show('forge')">خطة التطوير</button></div></section><section id="page" class="glass"></section></main><nav class="dock"><button onclick="show('home')"><b>⌂</b>الرئيسية</button><button onclick="show('apps')"><b>▦</b>التطبيقات</button><button onclick="show('ai')"><b>✳</b>Codex</button><button onclick="show('forge')"><b>↻</b>التطوير</button><button onclick="show('settings')"><b>⚙</b>الإعدادات</button></nav><script>
const entries=[['terminal','>_','الطرفية'],['files','▱','الملفات'],['skills','◇','المهارات'],['apps','▦','التطبيقات'],['forge','↻','التطوير'],['ai','✳','Codex'],['monitor','▥','المراقبة'],['settings','⚙','الإعدادات']];let state={};const $=id=>document.getElementById(id);function clock(){const d=new Date();$('clock').textContent=d.toLocaleTimeString('en-GB',{hour:'2-digit',minute:'2-digit'});$('date').textContent=d.toLocaleDateString('ar',{weekday:'long',month:'long',day:'numeric'})}clock();setInterval(clock,1000);for(const [id,icon,name] of entries){let b=document.createElement('button');b.className='app';let s=document.createElement('span');s.className='tile';s.textContent=icon;b.append(s,document.createTextNode(name));b.onclick=()=>show(id);$('apps').append(b)}function text(tag,t){const e=document.createElement(tag);e.textContent=t;return e}function show(id){$('home').style.display=id==='home'?'block':'none';$('page').style.display=id==='home'?'none':'block';if(id==='home')return;const p=$('page');p.replaceChildren();p.append(text('h2',entries.find(x=>x[0]===id)?.[2]||id));if(id==='ai'){p.append(text('p','Codex CLI: '+(state.codex_cli?.ok?'متاح':'غير مثبت أو فشل الفحص')),text('p','App Server help: '+(state.app_server_help?.ok?'متاح':'لم ينجح الفحص')),text('small','نجاح help لا يثبت نجاح المحادثة أو تسجيل الدخول. لا يتم تنفيذ أوامر من الواجهة.'))}else if(id==='forge'){for(const t of ['فحص البيئة — V0.1','اختبار اتصال Codex الحقيقي','بناء APK مستقل','التطبيقات والمهارات','Guardian وRecovery ثم التحديثات'])p.append(text('p','◦ '+t))}else if(id==='settings'){let b=text('button','تبديل الوضع الفاتح / الداكن');b.className='action';b.onclick=()=>{document.body.classList.toggle('dark');localStorage.setItem('nexus-dark',document.body.classList.contains('dark')?'1':'0')};p.append(b)}else if(id==='monitor'){p.append(text('p','المعمارية: '+(state.arch||'—')),text('p','المساحة: '+(state.free_gib??'—')+' GiB'),text('p','Python: '+(state.python||'—')));for(const [k,v] of Object.entries(state.tools||{}))p.append(text('p',k+': '+(v?'متاح':'غير متاح')))}else if(id==='apps'){for(const [key,icon,name] of entries){if(key==='apps')continue;let b=text('button',icon+' '+name);b.className='action';b.style.margin='5px';b.onclick=()=>show(key);p.append(b)}}else p.append(text('p','هذه الوحدة مخططة للإصدار التالي ولم تُفعّل بعد.'));}try{document.body.classList.toggle('dark',localStorage.getItem('nexus-dark')==='1')}catch(e){}async function update(){try{const r=await fetch('/api/status',{cache:'no-store'});if(!r.ok)throw Error();state=await r.json();$('arch').textContent=state.arch;$('ram').textContent=state.ram_pct===null?'غير متاح':state.ram_pct+'%';$('bar').value=state.ram_pct??0;$('disk').textContent=state.free_gib+' GiB';$('codex').textContent=state.codex_cli.ok?'CLI متاح':'غير متاح'}catch(e){$('codex').textContent='انقطع الاتصال'}}update();setInterval(update,5000);
</script></body></html>'''

def main():
    ap=argparse.ArgumentParser(); ap.add_argument('--probe-only', action='store_true'); ap.add_argument('--port',type=int,default=8765); args=ap.parse_args()
    if not 1024<=args.port<=65535: ap.error('Choose port 1024–65535')
    if ROOT.is_symlink() or (ROOT.exists() and not (ROOT / '.nexus-v01').is_file()): raise SystemExit('Workspace exists or is a symlink; refusing to overwrite.')
    ROOT.mkdir(mode=0o700, exist_ok=True)
    for name,body in {**DOCS,'.nexus-v01':'Nexus prototype\n'}.items():
        try:
            with (ROOT/name).open('x',encoding='utf8') as f:f.write(body)
        except FileExistsError: pass
    info=probe(); print(json.dumps(info,ensure_ascii=False,indent=2),flush=True)
    if args.probe_only:return
    class Handler(BaseHTTPRequestHandler):
        def do_GET(self):
            if self.headers.get('Host') != f'127.0.0.1:{args.port}': self.send_error(403);return
            path=urlsplit(self.path).path
            if path=='/': data=HTML.encode();ctype='text/html; charset=utf-8'
            elif path=='/api/status': data=json.dumps({**info,**metrics()}).encode();ctype='application/json'
            else:self.send_error(404);return
            self.send_response(200);self.send_header('Content-Type',ctype);self.send_header('Cache-Control','no-store');self.send_header('X-Content-Type-Options','nosniff');self.send_header('Content-Security-Policy',"default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'");self.send_header('Content-Length',str(len(data)));self.end_headers();self.wfile.write(data)
        def log_message(self,*args):pass
    try: server=ThreadingHTTPServer(('127.0.0.1',args.port),Handler)
    except OSError as e:raise SystemExit(f'Cannot start: {e}. Try --port 8766')
    print(f'Open http://127.0.0.1:{args.port}/ in Android browser. Ctrl+C to stop.',flush=True)
    try:server.serve_forever()
    except KeyboardInterrupt:pass
    finally:server.server_close()
if __name__=='__main__':main()
