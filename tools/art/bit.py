# Bit: 32x32 frames. Purple gumdrop body, green handset worn like droopy headphones, coiled cord tail.
from gen import *
N=32
# palette chars: 0-4 violet body, a-e green handset, K ink, W white, p blush, q mouth red, y gold, s/S sweat, z zzz, P belly light
MP={**{str(i):RAMPS['violet'][i] for i in range(5)},**{'abcde'[i]:RAMPS['green'][i] for i in range(5)},
 'K':'#141026','W':'#FFFFFF','p':'#E3498F','P':'#FF8DB0','q':'#94194C','y':'#FFD147','Y':'#A84A1E','s':'#27A6DE','S':'#DDFFF4','z':'#B9B2DC'}
def body_rows(squash=0):
    # half widths of the body per row, from row 9 down to 28 (gumdrop)
    hw=[4,6,8,9,10,10,11,11,11,12,12,12,12,12,12,12,11,10]
    if squash>0: hw=[5,8,9,10,11,11,12,12,12,13,13,13,13,13,12,11]
    if squash<0: hw=[3,5,7,8,9,9,10,10,10,10,11,11,11,11,11,11,11,11,10,9]
    return hw
def frame(squash=0,eyes='open',mouth='smile',feet='flat',arms='down',dy=0,extra=()):
    g=[['.']*N for _ in range(N)]
    hw=body_rows(squash);bot=28+dy;top=bot-len(hw)+1
    def put(x,y,c):
        if 0<=x<N and 0<=y<N: g[y][x]=c
    ins=lambda x,y: top<=y<=bot and abs(x-15.5)<hw[y-top]
    # feet
    fy=29+(0 if feet=='flat' else 0)
    for x0 in (9,18):
        yy=fy-(1 if (feet=='L' and x0==9) or (feet=='R' and x0==18) else 0)
        for x in range(x0,x0+5): put(x,yy,'2' if x<x0+3 else '1'); put(x,yy+1,'0')
        put(x0-1,yy,'0');put(x0+5,yy,'0');put(x0,yy-1,'1');put(x0+4,yy-1,'1')
    # cord tail: gold-green coil at right
    # body
    H=len(hw)
    for y in range(top,bot+1):
        for x in range(N):
            if ins(x,y):
                w=hw[y-top];u=(x-15.5)/w;v=(y-top)/(H-1)
                # light from upper-left; terminator curves with the form
                dl=((u+0.38)**2*0.8+(v-0.22)**2*2.6)**.5
                ds=((u+0.30)**2*0.75+(v-0.30)**2*1.9)**.5
                t='3' if dl<0.40 else '1' if ds>0.98 else '2'
                if 0.40<=dl<0.47 and (x+y)%2==0: t='3'
                if 0.91<ds<=0.98 and (x+y)%2==0: t='1'
                g[y][x]=t
    # bounce light, rim on lower right
    for y in range(top+7,bot-1):
        w=hw[y-top]; put(int(15.5+w-1),y,'2') if y%1==0 and y>bot-8 else None
    # outline
    for y in range(N):
        for x in range(N):
            if g[y][x]=='.' and any(ins(x+a,y+b) for a,b in((1,0),(-1,0),(0,1),(0,-1))): g[y][x]='0'
    # specular
    for x,y in ((9,top+6),(9,top+7),(10,top+5)): put(x,y,'4')
    # belly: lighter dithered patch lower center
    # handset: bar over the head, ear cups drooping at the sides
    hy=top-3
    for x in range(8,24):
        put(x,hy,'d' if x<20 else 'c');put(x,hy+1,'c');put(x,hy+2,'b')
        put(x,hy-1,'a')
        if not(ins(x,hy+3)): put(x,hy+3,'a')
    for i,(y0) in enumerate(range(hy,hy+8)):
        for x in range(3,9): put(x,y0,'c')
        for x in range(23,29): put(x,y0,'c')
    # cup shading/shape
    def cup(x0,flip):
        for y in range(8):
            for x in range(6):
                Y=hy+y;X=x0+x
                corner=(x in(0,5) and y==7) or (y==0 and ((x==0 and not flip) or (x==5 and flip)))
                if corner: put(X,Y,'.' if not ins(X,Y) else g[Y][X]);continue
                c='c'
                if y==0 or (x==0 and y<5): c='d'
                if y>=6 or x==5: c='b'
                if y==1 and x==1: c='e'
                put(X,Y,c)
        # holes in the ear/mouth piece
        for (x,y) in((2,4),(4,4),(3,5),(2,6),(4,6)): put(x0+x,hy+y,'a')
    # smooth join
    cup(3,False);cup(23,True)
    for y in range(N):
        for x in range(N):
            if g[y][x]=='.' or g[y][x] in '0123':
                n=[g[y+b][x+a] for a,b in((1,0),(-1,0),(0,1),(0,-1)) if 0<=x+a<N and 0<=y+b<N]
                if g[y][x]=='.' and any(c in 'bcde' for c in n): g[y][x]='a'
    # coiled cord from the left cup to the body
    for i in range(9):
        cx=[2,1,1,2,3,3,2,1,2][i]; yy=hy+8+i
        if yy<bot-1:
            put(cx,yy,'d' if i%4<2 else 'c'); 
            for a in(-1,1):
                if g[yy][cx+a]=='.': put(cx+a,yy,'a')
    # face
    ey=top+(8 if squash<=0 else 7)
    for x0 in (9,18):
        if eyes in('open','wide','up'):
            hh=5 if eyes!='wide' else 6
            for y in range(hh):
                for x in range(5):
                    if (x in(0,4) and y in(0,hh-1)): continue
                    put(x0+x,ey+y,'W' if eyes=='wide' else 'K')
            if eyes=='wide':
                put(x0+2,ey+2,'K');put(x0+2,ey+3,'K');put(x0+1,ey+2,'K');put(x0+1,ey+3,'K')
                for y in range(1,hh-1): put(x0-1,ey+y,'0');put(x0+5,ey+y,'0')
                for x in range(1,4): put(x0+x,ey-1,'0');put(x0+x,ey+hh,'0')
            else:
                put(x0+1,ey+1,'W');put(x0+2,ey+1,'W');put(x0+1,ey+2,'W');put(x0+3,ey+3,'2')
        elif eyes=='half':
            for x in range(5): put(x0+x,ey+2,'0')
            for x in range(1,4): put(x0+x,ey+3,'K')
            put(x0+1,ey+3,'W')
        elif eyes=='closed':
            for x in range(5): put(x0+x,ey+3,'K')
            put(x0,ey+2,'K');put(x0+4,ey+2,'K') if False else None
        elif eyes=='sleep':
            put(x0,ey+2,'K');put(x0+4,ey+2,'K')
            for x in range(1,4): put(x0+x,ey+3,'K')
        elif eyes=='happy':
            put(x0,ey+3,'K');put(x0+4,ey+3,'K');put(x0+1,ey+2,'K');put(x0+3,ey+2,'K');put(x0+2,ey+1,'K');
    # blush
    for x in (7,8,23,24): put(x,ey+5,'p') if ins(x,ey+5) else None
    put(8,ey+5,'P');
    my=ey+5
    if mouth=='smile':
        put(14,my,'K');put(17,my,'K');put(15,my+1,'K');put(16,my+1,'K')
    elif mouth=='open':
        for x in range(14,18): put(x,my,'K')
        for x in range(14,18): put(x,my+1,'q')
        put(15,my+2,'P');put(16,my+2,'P');put(14,my+2,'K');put(17,my+2,'K');put(15,my+3,'K');put(16,my+3,'K')
    elif mouth=='sleep':
        put(15,my+1,'K');put(16,my+1,'K');put(15,my+2,'q');put(16,my+2,'q');put(15,my+3,'K');put(16,my+3,'K')
    elif mouth=='panic':
        for i in range(8): put(12+i,my+1+(i%2),'K');put(12+i,my+3+(i%2),'K')
        for i in range(8): 
            for yy in range(my+2+(i%2),my+3+(i%2)): put(12+i,yy,'W')
    # arms
    def arm(pts,c='2'):
        for x,y in pts: put(x,y,c)
        for x,y in pts:
            for a,b in((1,0),(-1,0),(0,1),(0,-1)):
                if 0<=x+a<N and 0<=y+b<N and g[y+b][x+a]=='.': put(x+a,y+b,'0')
    if arms=='up':
        arm([(3,ey+6),(2,ey+5),(2,ey+4),(1,ey+3),(3,ey+5),(1,ey+4)]);arm([(28,ey+6),(29,ey+5),(29,ey+4),(30,ey+3),(28,ey+5),(30,ey+4)],'1')
    if arms=='wave':
        arm([(28,ey+6),(29,ey+5),(29,ey+4),(30,ey+3),(28,ey+5),(30,ey+4)],'2')
    if arms=='wave2':
        arm([(28,ey+7),(29,ey+7),(30,ey+6),(29,ey+6),(30,ey+7)],'2')
    for x,y,c in extra: put(x,y,c)
    return [''.join(r) for r in g]
def Z(x,y,n):
    p=[(x+i,y) for i in range(n)]+[(x+i,y+n-1) for i in range(n)]+[(x+n-1-i,y+i) for i in range(n)]
    return [(a,b,'z') for a,b in p]
def sweat(x,y): return [(x,y,'s'),(x,y+1,'S'),(x-1,y+2,'s'),(x,y+2,'S'),(x+1,y+2,'s'),(x-1,y+3,'s'),(x,y+3,'s'),(x+1,y+3,'s'),(x,y+4,'s')][1:8]
F={
'bit_idle_0':frame(),
'bit_idle_1':frame(squash=1),
'bit_blink_0':frame(eyes='half'),
'bit_blink_1':frame(eyes='closed'),
'bit_sleep_0':frame(squash=1,eyes='sleep',mouth='sleep',extra=Z(27,4,4)),
'bit_sleep_1':frame(squash=1,dy=0,eyes='sleep',mouth='smile',extra=Z(26,0,5)+Z(22,6,4)),
'bit_wave_0':frame(eyes='happy',mouth='open',arms='wave'),
'bit_wave_1':frame(eyes='happy',mouth='open',arms='wave2'),
'bit_panic_0':frame(squash=-1,eyes='wide',mouth='panic',arms='up',feet='L',extra=sweat(2,1)+sweat(29,2)),
'bit_panic_1':frame(squash=-1,eyes='wide',mouth='panic',arms='up',feet='R',extra=sweat(1,3)+sweat(30,0)),
}
if __name__=='__main__':
    S=7;im=Image.new('RGBA',(5*(32*S+10),2*(32*S+24)),'#1A1633');dr=ImageDraw.Draw(im)
    for i,(n,r) in enumerate(F.items()):
        assert len(r)==32 and all(len(q)==32 for q in r)
        x,y=(i%5)*(32*S+10)+5,(i//5)*(32*S+24)+4
        paint(r,MP,S,im,(x,y));dr.text((x,y+32*S+2),n,fill='#fff')
    im.save('bit.png')
