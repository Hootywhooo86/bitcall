from scene import *
ics=load();out={
 'format':'rows of equal length; one char = one art pixel; "." = transparent. Resolve chars through the sprite palette: digits 0-4 = primary ramp [outline,shadow,mid,light,spec], a-e = secondary ramp in the same order, other chars = fixed. Re-tint an icon by swapping its ramp name.',
 'ramps':RAMPS,
 'fixed':FIX,
 'mascotPalette':MP,
 'neutrals':dict(ink='#141026',bg='#0F0D20',deck='#141026',surface='#1F1A40',surface2='#2F285C',line='#4A4378',lineLight='#6A5FA6',textDim='#B9B2DC',text='#FBF6FF',lcd='#0E2433',lcdText='#6BEB6E',lcdDim='#6BC9A8'),
 'sky':SKY,
 'icons':{},'mascot':{k:F[k] for k in F},
 'mascotAnimations':{'idle':[['bit_idle_0',600],['bit_idle_1',600]],'blink':[['bit_blink_0',60],['bit_blink_1',90],['bit_blink_0',60]],'sleep':[['bit_sleep_0',1100],['bit_sleep_1',1100]],'wave':[['bit_wave_0',180],['bit_wave_1',180]],'panic':[['bit_panic_0',110],['bit_panic_1',110]]}}
for n,v in ics.items(): out['icons'][n]=dict(size=16,primary=v['p'],secondary=v['s'],rows=build(v))
for n,v in out['icons'].items():
    assert len(v['rows'])==16 and all(len(r)==16 for r in v['rows']),n
    P=pal(v['primary'],v['secondary']);assert all(c=='.' or c in P for r in v['rows'] for c in r),n
for n,r in out['mascot'].items():
    assert len(r)==32 and all(len(q)==32 for q in r),n
    assert all(c=='.' or c in MP for q in r for c in q),n
json.dump(out,open('sprites.json','w'),indent=1)
a=Image.open('icons.png').convert('RGB');b=Image.open('bit.png').convert('RGB')
im=Image.new('RGB',(max(a.width,b.width),a.height+b.height+60),'#1A1633');im.paste(b,(0,0));im.paste(a,(0,b.height))
d=ImageDraw.Draw(im)
for i,(n,r) in enumerate(RAMPS.items()):
    for j,c in enumerate(r): d.rectangle((10+i*140+j*24,a.height+b.height+8,33+i*140+j*24,a.height+b.height+32),fill=c)
    d.text((10+i*140,a.height+b.height+36),n,fill='#fff')
im.save('sheet.png');print(len(out['icons']),len(out['mascot']))
def L(h):
    v=[x/255 for x in hx(h)];v=[x/12.92 if x<=.04045 else((x+.055)/1.055)**2.4 for x in v];return .2126*v[0]+.7152*v[1]+.0722*v[2]
def K(a,b):
    a,b=sorted((L(a),L(b)));return round((b+.05)/(a+.05),1)
N=out['neutrals']
print({n:(K(r[2],N['ink']),K(r[2],'#FFFFFF')) for n,r in RAMPS.items()})
print('text/s2',K(N['text'],N['surface2']),'dim/s2',K(N['textDim'],N['surface2']),'dim/surface',K(N['textDim'],N['surface']),'lcd',K(N['lcdText'],N['lcd']),K(N['lcdDim'],N['lcd']),'red light on s',K('#FF7A66',N['surface2']),'gold',K('#FFD147',N['surface2']))
