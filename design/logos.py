"""Crescent's three marks: writes design/logos/*.svg. With --android <res/drawable> also the launcher icon."""
import math, os, sys
OUT=os.path.join(os.path.dirname(os.path.abspath(__file__)),'logos')
def crescent(cx,cy,R,dx,dy,r):
    """Path of circle (cx,cy,R) minus circle (cx+dx,cy+dy,r)."""
    d=math.hypot(dx,dy); a=(d*d+R*R-r*r)/(2*d); h=math.sqrt(max(0,R*R-a*a))
    ux,uy=dx/d,dy/d
    p1=(cx+a*ux-h*uy, cy+a*uy+h*ux); p2=(cx+a*ux+h*uy, cy+a*uy-h*ux)
    return p1,p2
def f(v): return ('%.2f'%v).rstrip('0').rstrip('.')
def cres_path(cx,cy,R,dx,dy,r,tip=0):
    p1,p2=crescent(cx,cy,R,dx,dy,r)
    # big arc on the outside, small arc back on the inside
    return f"M{f(p1[0])} {f(p1[1])}A{f(R)} {f(R)} 0 1 1 {f(p2[0])} {f(p2[1])}A{f(r)} {f(r)} 0 1 0 {f(p1[0])} {f(p1[1])}Z"
def pebble(cx,cy,hw,hh,n=3.4,rot=0,steps=48):
    """Superellipse as smooth cubic-ish polygon (quadratic midpoints)."""
    pts=[]
    for i in range(steps):
        t=2*math.pi*i/steps; c,s=math.cos(t),math.sin(t)
        x=math.copysign(abs(c)**(2/n),c)*hw; y=math.copysign(abs(s)**(2/n),s)*hh
        a=math.radians(rot); pts.append((cx+x*math.cos(a)-y*math.sin(a), cy+x*math.sin(a)+y*math.cos(a)))
    return pts
def smooth(pts):
    m=len(pts); d=f"M{f((pts[-1][0]+pts[0][0])/2)} {f((pts[-1][1]+pts[0][1])/2)}"
    for i in range(m):
        q=pts[i]; nx=pts[(i+1)%m]
        d+=f"Q{f(q[0])} {f(q[1])} {f((q[0]+nx[0])/2)} {f((q[1]+nx[1])/2)}"
    return d+"Z"

NIGHT='#101828'; NIGHT2='#22304C'; MILK='#FBFAF8'; MILK2='#DDE3EF'; SHEEN='#8FB2FF'; SHEEN2='#5B86F2'; PEACH='#FFA978'; PEACH2='#F58A52'; MIST='#C9D0DD'; INK='#172033'

# ---- A: the sheen key. One pebble key; its light gathers on the side facing the thumb, a crescent.
rot=-8
body=pebble(54,54,24,24,2.9,rot)
A_body=smooth(body)
inner=smooth(pebble(50.2,49.8,17.6,17.6,2.7,rot))
A_defs=f'''<linearGradient id="a1" x1=".2" y1="0" x2=".75" y2="1"><stop offset="0" stop-color="#FFFFFF"/><stop offset="1" stop-color="{MILK2}"/></linearGradient>
<linearGradient id="a2" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#D9E4FF"/><stop offset=".55" stop-color="{SHEEN}"/><stop offset="1" stop-color="{SHEEN2}"/></linearGradient>
<linearGradient id="a0" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="{NIGHT2}"/><stop offset="1" stop-color="{NIGHT}"/></linearGradient>'''
A_fg=f'<path d="{A_body}" fill="url(#a2)"/><path d="{inner}" fill="url(#a1)"/>'
A_glyph=f'<path fill-rule="evenodd" d="{A_body}{inner}" fill="currentColor"/>'

# ---- B: the thumb arc. Seven stones set along the sweep of a thumb; together they make the crescent.
B=[]
SZ=[3.1,4.9,6.6,7.6,6.6,4.9,3.1]; RR=22.6; GAP=2.2
ang=[0.0]
for i in range(1,7): ang.append(ang[-1]+(SZ[i-1]+SZ[i]+GAP)/RR)   # even gaps along the arc
mid=ang[3]
for i in range(7):
    a=math.pi+(ang[i]-mid)              # opens to the right, like a C
    B.append((54+RR*math.cos(a), 54+RR*math.sin(a), SZ[i], math.degrees(a)))
cxm=(min(x-s for x,y,s,a in B)+max(x+s for x,y,s,a in B))/2
B=[(x+54-cxm-1.2,y,s,a) for x,y,s,a in B]
B_defs=f'''<linearGradient id="b0" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#E4E8F0"/><stop offset="1" stop-color="{MIST}"/></linearGradient>
<linearGradient id="b1" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#33456B"/><stop offset="1" stop-color="{INK}"/></linearGradient>
<linearGradient id="b2" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="{PEACH}"/><stop offset="1" stop-color="{PEACH2}"/></linearGradient>'''
def stone(x,y,s,a,fill): return f'<path d="{smooth(pebble(x,y,s*1.04,s*.98,2.8,a+90,32))}" fill="{fill}"/>'
B_fg=''.join(stone(x,y,s,a,'url(#b2)' if i==3 else 'url(#b1)') for i,(x,y,s,a) in enumerate(B))
B_glyph=''.join(stone(x,y,s,a,'currentColor') for x,y,s,a in B)

# ---- C: the caret moon. A crescent that is also a C, with the text cursor standing in its opening.
C_moon=cres_path(57,54,24,11.6,0,18.8)
C_defs=f'''<linearGradient id="c0" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#FFB88E"/><stop offset="1" stop-color="{PEACH2}"/></linearGradient>
<linearGradient id="c1" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#2B3B60"/><stop offset=".7" stop-color="{INK}"/></linearGradient>'''
C_caret='<rect x="67.2" y="41.6" width="6" height="24.8" rx="3"/>'
C_fg=f'<path d="{C_moon}" fill="url(#c1)" stroke="url(#c1)" stroke-width="2.4" stroke-linejoin="round"/><g fill="{MILK}">{C_caret}</g>'
C_glyph=f'<path d="{C_moon}" fill="currentColor" stroke="currentColor" stroke-width="2.4" stroke-linejoin="round"/><g fill="currentColor">{C_caret}</g>'

def wrap(defs,inner,vb='0 0 108 108',title='',extra=''):
    return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{vb}" role="img" aria-label="{title}"{extra}>\n<defs>{defs}</defs>\n{inner}\n</svg>\n'
SQ=smooth(pebble(54,54,36,36,4.6,0,64))   # 72dp visible mask, squircle
logos={'a-sheen-key':(A_defs,'<rect width="108" height="108" fill="url(#a0)"/>',A_fg,A_glyph,'Sheen key'),
       'b-thumb-arc':(B_defs,'<rect width="108" height="108" fill="url(#b0)"/>',B_fg,B_glyph,'Thumb arc'),
       'c-caret-moon':(C_defs,'<rect width="108" height="108" fill="url(#c0)"/>',C_fg,C_glyph,'Caret moon')}
os.makedirs(OUT,exist_ok=True)
for k,(d,bg,fg,gl,t) in logos.items():
    # 1. primary icon: the 72 dp visible area, squircle
    open(f'{OUT}/{k}-icon.svg','w').write(wrap(d+f'<clipPath id="{k[0]}m"><path d="{SQ}"/></clipPath>',f'<g clip-path="url(#{k[0]}m)">{bg}{fg}</g>','18 18 72 72',t+' icon'))
    # 2. monochrome glyph (currentColor), tight box
    open(f'{OUT}/{k}-glyph.svg','w').write(wrap('',gl,'24 24 60 60',t+' glyph',' color="#172033"'))
    # 3. adaptive icon: full 108 dp layers with the 66 dp safe zone and mask shapes marked
    guides='<g fill="none" stroke="#E0526A" stroke-width=".6"><circle cx="54" cy="54" r="33" stroke-dasharray="2 1.6"/><circle cx="54" cy="54" r="36"/><path d="%s" stroke="#2F6BFF"/></g>'%SQ
    open(f'{OUT}/{k}-adaptive-safe-zone.svg','w').write(wrap(d,f'{bg}{fg}{guides}','0 0 108 108',t+' adaptive icon with its 66 dp safe zone'))
    open(f'{OUT}/{k}-adaptive-background.svg','w').write(wrap(d,bg,'0 0 108 108',t+' adaptive background'))
    open(f'{OUT}/{k}-adaptive-foreground.svg','w').write(wrap(d,fg,'0 0 108 108',t+' adaptive foreground'))

# ---- all three side by side, to compare: the icon, the glyph on light and dark and at the sizes a status bar uses, the adaptive crop
def at(x,y,w,vb,inner,extra=''): return f'<svg x="{x}" y="{y}" width="{w}" height="{w}" viewBox="{vb}"{extra}>{inner}</svg>'
W,GAPX=200,40; page=[]; defs=''
for i,(k,(d,bg,fg,gl,t)) in enumerate(logos.items()):
    x=GAPX+i*(W+GAPX); m=x+W/2
    defs+=d+f'<clipPath id="{k[0]}s"><path d="{SQ}"/></clipPath>'
    page.append(f'<text x="{m}" y="52" text-anchor="middle" font-size="20" font-weight="700">{t}</text>')
    page.append(at(x+20,78,160,'18 18 72 72',f'<g clip-path="url(#{k[0]}s)">{bg}{fg}</g>'))
    page.append(at(x+8,268,88,'24 24 60 60',gl,' color="#172033"'))
    page.append(f'<rect x="{x+104}" y="268" width="88" height="88" rx="20" fill="#101828"/>'+at(x+114,278,68,'24 24 60 60',gl,' color="#FBFAF8"'))
    page.append(''.join(at(x+q,378+(32-z)/2,z,'24 24 60 60',gl,' color="#172033"') for q,z in ((46,32),(98,24),(140,16))))
    page.append(at(x+20,438,160,'0 0 108 108',f'{bg}{fg}{guides}'))
open(f'{OUT}/compare.svg','w').write(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {3*W+4*GAPX} 630" role="img" aria-label="The three marks side by side" font-family="Atkinson Hyperlegible Next, system-ui, sans-serif" fill="#172033">\n<defs>{defs}</defs>\n<rect width="100%" height="100%" fill="#F4F6FA"/>\n'+'\n'.join(page)+'\n</svg>\n')

# ---- the launcher icon, as Android vectors: logos.py --android <res/drawable>
if '--android' in sys.argv:
    res=sys.argv[sys.argv.index('--android')+1]
    head='<?xml version="1.0" encoding="utf-8"?>\n<!-- Caret moon. Generated by design/logos.py: change it there. -->\n<vector xmlns:android="http://schemas.android.com/apk/res/android"%s\n    android:width="108dp"\n    android:height="108dp"\n    android:viewportWidth="108"\n    android:viewportHeight="108">\n'
    aapt='\n    xmlns:aapt="http://schemas.android.com/aapt"'
    def grad(attr,x0,y0,x1,y1,stops):
        return f'        <aapt:attr name="android:{attr}">\n            <gradient android:type="linear" android:startX="{x0}" android:startY="{y0}" android:endX="{x1}" android:endY="{y1}">\n'+''.join(f'                <item android:offset="{o}" android:color="{c}" />\n' for o,c in stops)+'            </gradient>\n        </aapt:attr>\n'
    dark=[(0,'#FF2B3B60'),(.7,'#FF172033'),(1,'#FF172033')]
    caret='M70.2,41.6 a3,3 0 0 1 3,3 v18.8 a3,3 0 0 1 -6,0 v-18.8 a3,3 0 0 1 3,-3 z'
    moon=C_moon
    open(f'{res}/ic_launcher_background.xml','w').write(head%aapt+'    <path android:pathData="M0,0 h108 v108 h-108 z">\n'+grad('fillColor',0,0,108,108,[(0,'#FFFFB88E'),(1,'#FFF58A52')])+'    </path>\n</vector>\n')
    open(f'{res}/ic_launcher_foreground.xml','w').write(head%aapt+f'    <path android:pathData="{moon}" android:strokeWidth="2.4" android:strokeLineJoin="round">\n'+grad('fillColor',33,30,72.4,78,dark)+grad('strokeColor',33,30,72.4,78,dark)+f'    </path>\n    <path android:pathData="{caret}" android:fillColor="#FFFBFAF8" />\n</vector>\n')
    open(f'{res}/ic_launcher_monochrome.xml','w').write(head%''+f'    <path android:pathData="{moon}" android:fillColor="#FFFFFFFF" android:strokeColor="#FFFFFFFF" android:strokeWidth="2.4" android:strokeLineJoin="round" />\n    <path android:pathData="{caret}" android:fillColor="#FFFFFFFF" />\n</vector>\n')
    # how far each mark reaches from the middle, against the 33 dp every mask keeps
    print('caret moon reaches', round(max(math.hypot(57-54,0)+24+1.2, math.hypot(73.2-54,66.4-54)),1), 'of 33 dp')
