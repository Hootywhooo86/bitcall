import json,sys
from PIL import Image,ImageDraw
RAMPS={ # 0 outline,1 shadow,2 mid,3 light,4 spec
'steel':['#1B1838','#4A4378','#8179B0','#B9B2DC','#F0ECFF'],
'bone':['#2E2747','#8C80AD','#D3CBE6','#FBF6FF','#FFFFFF'],
'violet':['#24114F','#5327A6','#8A55E6','#BC93FF','#EBD9FF'],
'green':['#0A3338','#0E6E55','#23B85F','#6BEB6E','#DBFF9E'],
'red':['#430D38','#94194C','#E0384F','#FF7A66','#FFC9A6'],
'gold':['#4F1D26','#A84A1E','#F09A22','#FFD147','#FFF6B0'],
'cyan':['#11275C','#1C5CA8','#27A6DE','#6BE6EE','#DDFFF4'],
'pink':['#45155A','#95287F','#E3498F','#FF8DB0','#FFD8D2'],
}
FIX={'K':'#141026','W':'#FFFFFF','R':'#E0384F','G':'#23B85F','V':'#8A55E6','C':'#27A6DE','Y':'#FFD147'}
def load():
    d={};cur=None
    for l in open('icons_src.txt'):
        l=l.rstrip('\n')
        if l.startswith('= '):
            _,n,a,b=l.split();cur=d[n]=dict(p=a,s=b,r=[])
        elif l: cur['r'].append(l)
    return d
def build(ic):
    r=ic['r'];w=max(map(len,r));r=[x.ljust(w,'.') for x in r];h=len(r)
    # crop to bbox
    xs=[x for x in range(w) if any(q[x]!='.' for q in r)];r=[q[xs[0]:xs[-1]+1] for q in r];w=len(r[0])
    assert w<=16 and h<=16,(w,h)
    ox=(16-w)//2;oy=(16-h)//2
    g=[['.']*16 for _ in range(16)]
    for y in range(h):
        for x in range(w): g[y+oy][x+ox]=r[y][x]
    at=lambda x,y:g[y][x] if 0<=x<16 and 0<=y<16 else '.'
    o=[['.']*16 for _ in range(16)]
    for y in range(16):
        for x in range(16):
            c=g[y][x]
            if c in '#@':
                same=lambda dx,dy: at(x+dx,y+dy)!='.' and (at(x+dx,y+dy)==c or at(x+dx,y+dy) not in '#@')
                up,le,dn,ri=same(0,-1),same(-1,0),same(0,1),same(1,0)
                t=2
                if not up or (not le and dn): t=3
                if not dn or (not ri and up): t=1
                if not up and not dn: t=2
                if not up and not le and dn and ri: t=4
                if not up and not le and not dn and not ri: t=3
                o[y][x]=str(t) if c=='#' else 'abcde'[t]
            elif c=='.':
                if any(at(x+a,y+b)!='.' for a,b in((0,1),(1,0),(0,-1),(-1,0))): o[y][x]='0'
            elif c.isdigit(): # explicit: 1-3 primary shadow tones, 6 = secondary shadow
                o[y][x]='b' if c=='6' else '1'
            else: o[y][x]=c
    return [''.join(q) for q in o]
def pal(p,s):
    d=dict(FIX)
    for i in range(5): d[str(i)]=RAMPS[p][i]; d['abcde'[i]]=RAMPS[s][i]
    return d
def paint(rows,pl,sc=1,im=None,xy=(0,0)):
    if im is None: im=Image.new('RGBA',(len(rows[0])*sc,len(rows)*sc))
    dr=ImageDraw.Draw(im)
    for y,q in enumerate(rows):
        for x,c in enumerate(q):
            if c!='.':
                X,Y=xy[0]+x*sc,xy[1]+y*sc;dr.rectangle((X,Y,X+sc-1,Y+sc-1),fill=pl[c])
    return im
if __name__=='__main__':
    ics=load();print(len(ics))
    S=6;cols=10;cw,ch=16*S+18,16*S+26
    im=Image.new('RGBA',(cols*cw,-(-len(ics)//cols)*ch),'#1A1633');dr=ImageDraw.Draw(im)
    for i,(n,v) in enumerate(ics.items()):
        x,y=(i%cols)*cw+9,(i//cols)*ch+6
        paint(build(v),pal(v['p'],v['s']),S,im,(x,y));dr.text((x,y+16*S+2),n,fill='#fff')
    im.save('icons.png')
