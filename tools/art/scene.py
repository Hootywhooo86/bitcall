import math,random,json
from gen import *; from bit import F,MP
from PIL import ImageFont
FONT='/home/user/bitcall/android/app/src/main/res/font/jersey10.ttf'
BAY=[0,8,2,10,12,4,14,6,3,11,1,9,15,7,13,5]
W,H=206,446; PX=2
SKY={
'dawn':dict(sky=['#2B2A6B','#5A3E97','#A8519E','#EE7A8D','#FFB48A','#FFE3A8'],far='#8A4F96',hill=['#5B3A86','#7C4C9C'],city='#47307A',win='#FFD147',ground=['#1F5A5C','#2E8562','#6CCB6B'],star=.25,sun=('#FFF6B0',40)),
'day':dict(sky=['#1E5FC4','#2F86E0','#4FAAF0','#7FCBF7','#B4E6FA','#E4F8F4'],far='#7FB4E6',hill=['#4A8FC9','#5FB0C4'],city='#3C6FB4',win='#CFF1FF',ground=['#1C7A5C','#33A860','#8FE36A'],star=0,sun=('#FFF6B0',22)),
'dusk':dict(sky=['#1B1650','#3E2178','#7A2E8E','#C6408A','#F56F76','#FFB765'],far='#6B2C80',hill=['#43236F','#562A7C'],city='#2A1A5A',win='#FFD147',ground=['#152F4F','#1E5560','#3E9468'],star=.45,sun=('#FFD147',58)),
'night':dict(sky=['#0B0A20','#120F33','#1A1748','#25205F','#332C78','#463C90'],far='#2A2566',hill=['#1C1A4C','#232058'],city='#131136',win='#FFD147',ground=['#0D1C36','#12324A','#1F5A5C'],star=1,sun=('#F0ECFF',26)),
}
def hx(c): return tuple(int(c[i:i+2],16) for i in(1,3,5))
class C:
    def __init__(s,w,h): s.w,s.h=w,h;s.im=Image.new('RGB',(w*PX,h*PX));s.d=ImageDraw.Draw(s.im)
    def r(s,x,y,w,h,c):
        if w>0 and h>0: s.d.rectangle((x*PX,y*PX,(x+w)*PX-1,(y+h)*PX-1),fill=c)
    def spr(s,rows,pl,x,y): paint(rows,pl,PX,s.im,(x*PX,y*PX))
    def t(s,x,y,txt,c,n=1,shadow=None,anchor='l',sc=None): # n = font pixel in device px; x,y in AP, y = cap top
        f=ImageFont.truetype(FONT,1400/75*n);s.d.fontmode='1'
        w=s.d.textlength(txt,font=f);X=x*PX-(w/2 if anchor=='m' else w if anchor=='r' else 0);X=round(X);Y=y*PX
        if shadow: s.d.text((X+n,Y+n+10*n),txt,font=f,fill=shadow,anchor='ls')
        s.d.text((X,Y+10*n),txt,font=f,fill=c,anchor='ls')
def ridge(x,seed,amp,per):
    v=0
    for k,(a,p) in enumerate(((1,1),(.5,.43),(.22,.19))):
        ph=(seed*37.7*(k+1))%per
        t=((x+ph)/(per*p))%1; v+=a*(1-abs(2*t-1))
    return int(round(amp*v/1.72))
def soft(x,seed,amp,per): return int(round(amp*(.5+.32*math.sin((x+seed)*2*math.pi/per)+.18*math.sin((x*2.3+seed*3)*2*math.pi/per))))
def scene(c,tod,top,gy,seed=3):
    s=SKY[tod];hor=gy-26 # horizon
    n=len(s['sky']);bh=(hor-top)/n
    for y in range(top,gy):
        b=(y-top)/bh; i=min(n-1,int(b)); fr=b-i
        c.r(0,y,c.w,1,s['sky'][i])
        # 6-AP dithered seam only
        rem=(i+1)*bh-(y-top)
        if i<n-1 and rem<=6:
            lv=[14,11,8,6,4,2][min(5,int(rem))]//1
            for x in range(c.w):
                if BAY[(y&3)*4+(x&3)]<lv: c.r(x,y,1,1,s['sky'][i+1])
    rnd=random.Random(128)
    if s['star']:
        for k in range(int(70*s['star'])):
            x,y=rnd.randrange(c.w),top+int(rnd.random()**1.4*(hor-top)*.8)
            col=s['sky'][4] if k%3 else '#F0ECFF'
            c.r(x,y,1,1,col)
            if k%11==0:
                for a,b in((1,0),(-1,0),(0,1),(0,-1)): c.r(x+a,y+b,1,1,s['sky'][4])
    # sun / moon disc r=13
    col,pct=s['sun'];cx,cy=150,top+int((hor-top)*(.28 if tod!='dusk' and tod!='dawn' else .86));R=13
    for yy in range(-R,R+1):
        for xx in range(-R,R+1):
            if xx*xx+yy*yy<=R*R+4:
                k=col
                if tod=='night':
                    if (xx+4)**2+(yy+3)**2>R*R-10: k='#B9B2DC'
                    if (xx,yy) in((-4,-3),(-3,-3),(-4,-2),(3,4),(4,4),(3,5),(4,5),(5,-4),(-2,6)): k='#B9B2DC'
                if tod=='dusk' and yy>1 and yy%4==0: continue
                c.r(cx+xx,cy+yy,1,1,k)
    # clouds: 3 stacked-lobe pixel clouds
    for (x0,y0,w) in((18,.30,44),(104,.52,58),(-12,.70,50)):
        y=top+int((hor-top)*y0);i=min(n-1,int((y-top)/bh))
        hi=s['sky'][min(n-1,i+2)];lo=s['sky'][min(n-1,i+1)]
        for k,(dx,ww) in enumerate(((14,w//3),(8,int(w*.62)),(3,w-8),(0,w))): 
            c.r(x0+dx,y+k*2,ww,2,hi if k<2 else lo); 
        c.r(x0+int(w*.5),y+2,w//4,2,hi)
    # far mountains
    for x in range(c.w):
        h=ridge(x,seed,30,96); c.r(x,hor-h,1,h+26,s['far'])
        if h>21: c.r(x,hor-h,1,min(4,h-20)+(x&1),s['sky'][-1] if tod!='night' else '#5F55A8')
    # city: blocks with lit windows
    rnd=random.Random(9);x=0
    while x<c.w:
        w=rnd.choice((7,9,11,13));h=rnd.randrange(8,30) if x<120 or x>170 else rnd.randrange(6,14)
        c.r(x,hor-h+10,w,h+16,s['city'])
        if h>22: c.r(x+w//2,hor-h+5,1,5,s['city']); c.r(x+w//2,hor-h+4,1,1,'#FF7A66')
        for yy in range(hor-h+12,hor+8,3):
            for xx in range(x+2,x+w-1,2):
                if rnd.random()<(.5 if tod in('night','dusk') else .22): c.r(xx,yy,1,1,s['win'])
        x+=w+rnd.choice((0,1,2))
    # mid hills
    for x in range(c.w):
        h=soft(x,20,16,150);c.r(x,hor+8-h+8,1,h+30,s['hill'][0])
        c.r(x,hor+8-h+8,1,1,s['hill'][1])
    # near ground
    g=s['ground']
    for x in range(c.w):
        h=soft(x,75,8,206)+8;y=gy-h
        c.r(x,y,1,h,g[0]);c.r(x,y,1,1,g[2]);c.r(x,y+1,1,2+(x*7%3),g[1])
        if (x*13)%17==0: c.r(x,y-2,1,2,g[2]);c.r(x+1,y-1,1,1,g[1])
    return s,hor
def tower(c,x,base,on,col='#8179B0',dk='#4A4378'):
    for i in range(58):
        w=2+i//6;y=base-58+i
        c.r(x-w,y,1,1,col);c.r(x+w,y,1,1,dk)
        k=i%10
        if i>4: c.r(x-w+int(2*w*k/10),y,1,1,dk);
        if k==0: c.r(x-w,y,2*w,1,col)
    c.r(x,base-64,1,7,col);c.r(x-1,base-66,3,3,'#FF7A66' if on else '#94194C')
    if on:
        for a,b in((-3,0),(3,0),(0,-3)): c.r(x+a,base-65+b,1,1,'#E0384F')
def button(c,x,y,w,h,ramp,pressed=False):
    R=RAMPS[ramp];d=3
    if pressed: y+=2;d=1
    # outline with 2-step corner
    def rr(x,y,w,h,col,k=2):
        c.r(x+k,y,w-2*k,h,col);c.r(x,y+k,w,h-2*k,col)
        if k==2: c.r(x+1,y+1,w-2,h-2,col)
    rr(x,y,w,h+d,R[0]);rr(x+1,y+1,w-2,h+d-2,R[1],1);rr(x+1,y+1,w-2,h-2,R[2],1)
    c.r(x+2,y+1,w-4,1,R[3]);c.r(x+1,y+2,1,h-6,R[3]);c.r(x+2,y+2,2,1,R[4]);c.r(x+2,y+3,1,1,R[4])
    c.r(x+2,y+h-2,w-4,1,R[1])
def panel(c,x,y,w,h,fill='#1F1A40',lt='#6A5FA6',dk='#0F0D20'):
    c.r(x+1,y,w-2,h,dk);c.r(x,y+1,w,h-2,dk)
    c.r(x+2,y+1,w-4,h-2,lt);c.r(x+1,y+2,w-2,h-4,lt)
    c.r(x+2,y+2,w-4,h-4,fill);c.r(x+3,y+h-3,w-6,1,'#2F285C')
ICS=load()
def icon(c,n,x,y,ramp=None): v=ICS[n];c.spr(build(v),pal(ramp or v['p'],v['s']),x,y)
KEYS=[('1','VM'),('2','ABC'),('3','DEF'),('4','GHI'),('5','JKL'),('6','MNO'),('7','PQRS'),('8','TUV'),('9','WXYZ'),('*',''),('0','+'),('#','')]
def home(tod,typed='',bit='bit_idle_0'):
    c=C(W,H);gy=172
    s,hor=scene(c,tod,0,gy)
    tower(c,30,gy-10,True)
    c.spr(F[bit],MP,88,gy-42)
    # speech bubble
    if bit.startswith('bit_wave'):
        panel(c,120,gy-66,70,22,fill='#FBF6FF',lt='#D3CBE6',dk='#2E2747');c.r(124,gy-45,5,1,'#FBF6FF');c.r(123,gy-46,7,2,'#FBF6FF');c.r(122,gy-44,5,1,'#2E2747');c.r(121,gy-43,3,1,'#2E2747');c.r(122,gy-45,1,1,'#2E2747');c.r(123,gy-44,3,1,'#FBF6FF')
        c.t(155,gy-60,'2 missed!','#2E2747',1,anchor='m')
    # deck
    c.r(0,gy,W,H-gy,'#141026');c.r(0,gy,W,1,'#6A5FA6');c.r(0,gy+1,W,2,'#2F285C')
    for y in range(gy+3,H,1): 
        if y<gy+3: pass
    # LCD
    panel(c,6,gy+6,194,30,fill='#0E2433',lt='#4A4378',dk='#0B0A1A')
    if typed: c.t(103,gy+15,typed,'#6BEB6E',2,anchor='m');icon(c,'backspace',180,gy+13);icon(c,'person_add',10,gy+13)
    else: icon(c,'mic',10,gy+13);c.t(103,gy+16,'WHO ARE WE CALLING?','#6BC9A8',1,anchor='m')
    ky=gy+41;rs=['cyan','violet','pink','steel']
    for i,(d,sub) in enumerate(KEYS):
        x=6+(i%3)*66;y=ky+(i//3)*41;r=rs[i//3];button(c,x,y,62,34,r)
        dark='#141026'
        c.t(x+31,y+5,d,dark if r!='violet' else '#FFFFFF',2,anchor='m')
        if sub: c.t(x+31,y+27-3,sub,dark if r!='violet' else '#FFFFFF',1,anchor='m') if False else c.t(x+31,y+28-1-1,sub,dark if r!='violet' else '#FFFFFF',1,anchor='m')
    y=ky+4*41
    # call button overlaps nothing: tab bar beneath
    return c
def finish_home(c):
    gy=172;return c
def callscene(tod='night'):
    c=C(W,H);gy=236
    s,hor=scene(c,tod,0,gy,seed=11)
    tower(c,26,gy-8,True);tower(c,180,gy-8,True)
    # signal arcs/wire between towers
    for x in range(26,181):
        t=(x-26)/154;y=gy-70+int(22*4*t*(1-t));c.r(x,y,1,1,'#8179B0')
    for t in (.2,.45,.7): 
        x=26+int(154*t);y=gy-70+int(22*4*t*(1-t));c.r(x-2,y-1,5,3,'#6BEB6E');c.r(x-1,y-1,3,1,'#DBFF9E')
    # caller portrait frame floating like a stage screen
    panel(c,67,58,72,72,fill='#24114F',lt='#BC93FF');
    # placeholder portrait: 64x64 photo slot
    for y in range(64):
        for x in range(64):
            pass
    c.r(71,62,64,64,'#5327A6');c.spr([''.join(ch*2 for ch in r) for r in build(ICS['person']) for _ in(0,1)],pal('pink','bone'),87,84)
    c.spr(F['bit_wave_0'],MP,86,gy-40)
    c.t(103,18,'MOM','#FBF6FF',3,anchor='m',shadow='#24114F');c.t(103,38,'02:47','#6BEB6E',2,anchor='m',shadow='#0A3338')
    c.r(0,gy,W,H-gy,'#141026');c.r(0,gy,W,1,'#6A5FA6');c.r(0,gy+1,W,2,'#2F285C')
    it=[('mute','MUTE'),('keypad','KEYPAD'),('speaker','AUDIO'),('pause','HOLD'),('record','RECORD'),('note','NOTES'),('plus','ADD'),('merge','MERGE'),('sparkle','CUE')]
    for i,(n,l) in enumerate(it):
        x=6+(i%3)*66;y=gy+9+(i//3)*47;button(c,x,y,62,38,'steel' if i!=2 else 'cyan')
        if i!=2: # dark slate key
            c.r(x+2,y+2,58,33,'#2F285C');c.r(x+2,y+1,58,1,'#6A5FA6')
        icon(c,n,x+23,y+6);c.t(x+31,y+27-1,l,'#FBF6FF' if i!=2 else '#141026',1,anchor='m')
    button(c,38,gy+9+3*47+4,130,44,'red');icon(c,'hangup',95,gy+9+3*47+18-6,'bone')
    c.t(103,gy+9+3*47+34,'END','#FFFFFF',1,anchor='m')
    return c
def home_full(tod,**k):
    c=home(tod,**k);gy=172;y=gy+41+4*41
    button(c,38,y,130,24,'green');icon(c,'phone',95,y+4,'bone')
    ty=H-37;c.r(0,ty,W,37,'#1F1A40');c.r(0,ty,W,1,'#6A5FA6')
    for i,(n,l) in enumerate((('keypad','KEYPAD'),('recents','RECENTS'),('people','PEOPLE'),('voicemail','VMAIL'))):
        x=2+i*51
        if i==0: c.r(x+3,ty-2,43,37,'#2F285C');c.r(x+3,ty-2,43,2,'#FFD147')
        icon(c,n,x+17,ty+(3 if i else 2));c.t(x+25,ty+22,l,'#FBF6FF' if i==0 else '#B9B2DC',1,anchor='m')
    return c
if __name__=='__main__':
    ims=[home_full('dusk'),home_full('night',bit='bit_wave_0'),home_full('day',typed='(780) 555-1212'),callscene()]
    im=Image.new('RGB',(4*W*PX+30,H*PX))
    for i,c in enumerate(ims): im.paste(c.im,(i*(W*PX+10),0))
    im.save('scene_mock.png')
