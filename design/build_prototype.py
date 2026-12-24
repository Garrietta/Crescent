"""Puts the prototype together into one file: design/prototype/index.html.

Its colours are read from the app's own design/Palette.kt, its marks from logos.py, and its keyboards
(src/data.js) are layouts the app's solver made for the Fold's two screens.
"""
import json,os,re,runpy
HERE=os.path.dirname(os.path.abspath(__file__))
S=HERE+'/prototype/src/'
ns=runpy.run_path(HERE+'/logos.py')
L={k[0]:{'d':d,'bg':bg,'fg':fg,'gl':gl} for k,(d,bg,fg,gl,t) in ns['logos'].items()}; L['sq']=ns['SQ']
r=lambda f:open(S+f).read()
# the palette, straight from the app
K=open(HERE+'/../app/src/main/java/com/garrietta/crescent/design/Palette.kt').read()
N={'canvas':'canvas','line':'line','stoneTop':'stone1','stoneBottom':'stone2','fnTop':'fn1','fnBottom':'fn2','edge':'edge','sheen':'sheen','sheenBright':'sheen2','glow':'glow','shade':'shade','legend':'legend','hint':'hint','goTop':'peach1','goBottom':'peach2','goEdge':'peach-edge','goLit':'peach-lit','onGo':'on-peach','commit':'commit','live':'live','liveSoft':'live-soft','danger':'danger','dangerSoft':'danger-soft','downTop':'down1','downBottom':'down2','app':'app','app2':'app2','app3':'app3','ink':'ink','ink2':'ink2','hair':'hair'}
def pal(name):
    body=re.search(r'val '+name+r' = Palette\((.*?)\n    \)',K,re.S).group(1); out=''
    for k,css in N.items():
        v=re.search(r'\b'+k+r' = (?:(c|ca)\(0x([0-9A-F]+)\)|(0)\b)',body)
        assert v,(name,k)
        if v.group(3): out+=f'--{css}:#000;'+(f'--{css}-a:0;' if k in('glow','shade') else ''); continue
        h=v.group(2)
        if v.group(1)=='ca': out+=f'--{css}:#{h[2:]};--{css}-a:{int(h[:2],16)/255:.3f};'
        else: out+=f'--{css}:#{h};'
    return out
P=''.join(f'{sel}{{{pal(n)}}}\n' for sel,n in [(':root','DAY'),('[data-look=night]','NIGHT'),('[data-look=newmoon]','NEW_MOON'),('[data-finish=pebble]','PEBBLE_DAY'),('[data-finish=pebble][data-look=night]','PEBBLE_NIGHT'),('[data-finish=pebble][data-look=newmoon]','PEBBLE_NEW_MOON')])
css=r('font.css')+r('style.css').replace('/*PALETTE*/',P)
js='const LOGO='+json.dumps(L,separators=(',',':'))+';\n'+''.join(r(f) for f in ['icons.js','data.js','kb.js','lang.js','input.js','screens.js','bench.js'])
assert '</script' not in js
t=r('index.tpl.html').replace('/*CSS*/',css).replace('/*JS*/',js)
open(HERE+'/prototype/index.html','w').write(t)
print(len(t)//1024,'KB')
