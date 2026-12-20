"""Bake the service wardrobe. Dimensions and pivot-relative offsets are Minecraft pixels."""
from pathlib import Path
from PIL import Image,ImageColor
import json
out=Path('src/main/resources/assets/mcakingdoms/textures/entity/warfare')
out.mkdir(parents=True,exist_ok=True)
roles='local_watch line_guard ranged_guard mounted_patrol scout_courier engineer medic_bearer quartermaster_carrier officer_standard'.split()
dyes={'cloth':'dbdbdb','dark':'a9a9a9','iron':'788795','wool':'535563','leather':'884d31','strap':'533225','brass':'da9c53','linen':'e9dcb7','mail':'58616a','boot':'513b34','green':'486856','apron':'aa6843','canvas':'b18a5f','rust':'9b4636','slate':'374554'}
def color(m,d=0):
    return tuple(max(0,min(255,c+d)) for c in ImageColor.getrgb('#'+dyes.get(m,m)))+(255,)
def net(im,u,v,w,h,l,m,pattern=''):
    for side,(a,b,width,height) in enumerate([(0,l,l,h),(l,l,w,h),(l+w,l,l,h),(2*l+w,l,w,h),(l,0,w,l),(l+w,0,w,l)]):
        for j in range(height):
            for i in range(width):
                d=[-13,0,-9,-4,19,-28][side]
                if i==0:d-=18
                elif i==width-1:d-=9
                elif i==1:d+=9
                if j==height-1:d-=24
                elif j==0:d+=13
                if m=='iron' and i in (1,2):d+=25 if j!=1 else 49
                if m=='mail':d+=23 if (i+j)%2 else -18
                c=color(m,d)
                if side<4:
                    if pattern=='quilt' and (i+j)%4==0:c=color(m,d-22)
                    if pattern=='band' and j==height-2:c=color(m,35)
                    if pattern in ('wrap','boot') and (j+i//3)%3==0:c=color(m,d+27)
                    if pattern=='rivets' and j==1 and i in (1,width-2):c=color('brass')
                    if pattern=='bag' and j==height//2:c=color('strap')
                    if pattern=='bag' and i==width//2 and j in (height//2,height//2+1):c=color('brass')
                    if pattern=='leaf' and (i,j) in ((1,3),(1,2),(2,2),(2,1),(3,1),(0,2)):c=color('green')
                    if pattern=='pack':
                        if i in (1,width-2):c=color('strap')
                        if j==3:c=color('leather')
                        if j==4 and i in (1,width-2):c=color('brass')
                        if j in (5,6) and i in (width-4,width-3):c=color('linen')
                    if pattern=='apron' and ((i,j) in ((2,1),(3,1),(2,2),(5,4),(5,5),(6,5))):c=color('linen',-25)
                    if pattern=='roll' and i in (1,width-2):c=color('leather')
                    if pattern=='split' and i in (3,4) and j>height-4:c=color('slate')
                    if pattern=='ties' and i in (width//2-1,width//2) and j<4:c=color('strap' if j%2 else 'brass')
                    if pattern=='repair' and i<3 and j>=height-3:c=color('canvas',-30 if (j+i)%2 else 0)
                im.putpixel((u+a+i,v+b+j),c)
for n,role in enumerate(roles):
    im=Image.new('RGBA',(128,128))
    pieces=[]
    u=v=row=0
    def box(b,m,x,y,z,w,h,l,inflate=0,pattern='',tier=1,when=''):
        global u,v,row
        if u+2*(w+l)>128:u=0;v+=row;row=0
        assert v+h+l<=128
        net(im,u,v,w,h,l,m,pattern)
        pieces.append([b,1 if m=='cloth' else 2 if m=='dark' else 0,u,v,x,y,z,w,h,l,inflate,tier,when])
        u+=2*(w+l);row=max(row,h+l)
    def body(*a,**k):box('body',*a,**k)
    def head(*a,**k):box('head',*a,**k)
    coat=['green','dark','leather','slate','green','wool','linen','canvas','slate'][n]
    sleeve=['canvas','mail','green','slate','wool','linen','linen','leather','mail'][n]
    body(coat,-4,0,-2,8,12,4,.52,['quilt','split','ties','split','ties','quilt','ties','band','rivets'][n])
    for b,x in [('right_arm',-3),('left_arm',-1)]:
        box(b,sleeve,x,-2,-2,4,7 if n==5 else 10,4,.54,'wrap' if n==4 else 'band')
        box(b,'iron' if n in (1,8) else 'strap',x,5 if n!=2 or x==-1 else 3,-2,4,4 if n!=2 or x==-1 else 6,4,.67,'rivets' if n in (1,2,8) else 'band')
        if n in (1,5,6,8) or x==-1:
            box(b,'linen' if n==6 else 'cloth' if x==-1 else 'iron' if n in (1,8) else 'leather',x,-2,-2,4,4,4,.78,'leaf' if n==6 else 'band')
        box(b,'cloth',x,4,-2,4,1,4,.76,tier=2)
    for b in ['left_leg','right_leg']:
        box(b,'wool' if n in (0,2,5,6) else 'slate',-2,0,-2,4,12,4,.36)
        h=[4,7,5,8,6,4,4,6,7][n]
        box(b,'iron' if n in (1,8) else 'linen' if n==4 else 'boot',-2,12-h,-2,4,h,4,.55,'wrap' if n==4 else 'boot')
        if n in (1,3,6,8):
            box(b,'dark' if n!=6 else 'linen',-2,0,-2,4,4 if n!=3 else 5,4,.68,'band')
            box(b,'cloth',-2,3,-2,4,1,4,.71)
        if n==3:box(b,'iron',-1,5,-3,2,2,1,.12)
    body('strap',-4,8,-2,8,1,4,.7)
    body('brass',-1,8,-3,2,1,1,.16)
    body('cloth',-4,10,-2,8,1,4,.62,'',2)
    body('canvas',-4,9,-3,3,3,1,.03,'repair',when='repair')
    # A shaped facing covers the civilian bodice. The Scout and Carrier already wear load straps.
    if n not in (4,5,7):
        body('leather' if n in (0,2,3) else 'slate' if n in (1,8) else 'linen',-3,3,-3,6,4,1,.13,'ties' if n in (0,2,6) else 'rivets')
    if n==0:
        head('leather',-4,-8,-4,8,1,8,.68,'band')
        head('cloth',-5,-9,-4,8,1,8,.34)
        head('brass',-4,-8,-5,1,1,1,.14,tier=2)
        head('iron',-5,-7,-5,10,1,10,.12,tier=3)
        body('brass',2,9,-3,1,2,1,.09)
        body('brass',2,11,-3,2,1,1)
    if n in (1,3,8):
        head('iron',-4,-8,-4,8,2,8,.73,'rivets')
        head('iron',-3,-9,-3,6,1,6,.32)
        head('iron',-4,-6,3,8,4,1,.7,'band')
        body('mail',-4,0,-2,8,3,4,.81)
    if n==1:
        head('iron',-5,-7,-5,10,1,10,.32)
        head('brass',-1,-9,-5,2,3,1,.08,tier=3)
        for x in (-3,2):body('cloth',x,0,-3,1,12,6,.05)
    if n==2:
        head('green',-4,-8,-4,8,2,8,.86,'band')
        head('green',-3,-9,-4,6,1,7,.46)
        head('dark',-2,-10,-2,4,1,5,.18)
        head('green',-4,-6,3,8,6,1,.79)
        for x in (-4.5,3.5):head('green',x,-6,-4,1,5,8,.38,'band')
        body('dark',-4,0,-3,8,3,6,.32,'band')
        body('leather',-6,-2,3,3,10,3,.14,'rivets')
        body('cloth',-6,-2,3,3,1,3,.29)
        for x in (-6,-4):body('linen',x,-5,4,1,3,1)
        head('leather',-3,-9,-5,6,1,2,.18,'rivets',3)
    if n in (3,4):
        body('cloth',-4,-1,-2,8,2,4,.96,'wrap')
        body('cloth',1,1,3,2,8,1,.09,'band')
    if n==3:
        head('slate',-2,-9,1,4,2,6,.14)
        head('cloth',-1,-10,2,2,1,6,.12,'band',3)
        body('leather',-4,5,-3,8,1,6,.16,'rivets')
    if n in (4,7):
        for i in range(8):
            body('strap',i-4,i,-3,1,2,6,.16)
            if n==7:body('leather',3-i,i,-3,1,2,6,.21)
    if n==4:
        # Low folded cowl with an offset trailing point and a two-step scarf end.
        body('dark',-4,0,2,8,4,2,.2,'band')
        body('green',-4,-2,3,8,4,2,.22,'wrap')
        body('green',-3,2,4,5,2,1,.17,'band')
        body('cloth',2,4,4,2,6,1,.15,'band')
        body('cloth',3,10,4,1,2,1,.13)
        body('leather',-6,8,-3,2,3,5,.13,'bag')
        body('leather',-5,7,-4,4,4,2,.16,'bag')
        body('linen',-4,7,-4.4,2,1,1)
        body('rust',-3,8,-4.6,1,1,1,tier=3)
    if n==5:
        # Heavy shoulder yokes, projecting tool loops and separate apron flaps.
        for b,x in [('right_arm',-4),('left_arm',-1)]:
            box(b,'apron',x,-3,-3,5,2,6,.24,'rivets')
        for b in ('left_leg','right_leg'):
            box(b,'apron',-2,0,-3,4,4,1,.09,'band')
        body('leather',-6,8,1,3,4,3,.15,'bag')
        body('iron',-6,6,2,1,4,1,.23)
        body('apron',-3,2,-3,6,6,1,.21,'apron')
        for x in (-4,0):body('leather',x,9,-3,4,4,1,.08,'rivets')
        body('iron',-5,6,3,1,5,1)
        body('iron',-4,10,3,3,1,1)
        body('canvas',1,7,3,3,4,2,.08,'bag',3)
    if n==6:
        head('linen',-4,-8,-4,8,2,8,.68,'band')
        head('linen',-3,-9,-2,6,1,5,.2)
        body('dark',-4,1,-2,8,2,4,.84,'wrap')
        for x in (-4,1):body('leather',x,7,-4,3,4,2,.15,'bag')
        body('linen',-4,7,3,8,3,3,.12,'roll')
        body('apron',-3,3,3,6,4,2,.1,'bag',3)
    if n==7:
        for x in (-4,3):body('strap',x,-1,3,1,12,1,.11)
        body('canvas',-5,-1,4,10,11,4,.19,'pack')
        body('linen',-6,-5,5,12,4,4,.22,'roll')
        for x in (-6,5):body('strap',x,-1,5,1,8,2,.1,'rivets')
        body('dark',-5,-1,4,10,3,4,.31,'band')
        body('leather',-6,4,6,2,5,3,.16,'bag',3)
    if n==8:
        head('dark',-1,-11,-3,2,2,8,.12,'band')
        head('cloth',-1,-12,-2,2,1,6,.07,tier=3)
        body('dark',-4,-1,3,7,13,1,.18,'band')
        body('cloth',-4,0,-3,3,7,1,.29,'band')
        body('brass',-3,1,-4,2,2,1,.1,'rivets')
    if n==5:
        body('canvas',-4,6,-4,2,4,1,.06,'bag')
        body('iron',2,7,-4,1,4,1,.11)
        body('iron',1,7,-4,3,1,1,.12)
    if n==6:
        box('right_arm','linen',-3,-2,-2,4,5,4,.91,'leaf',3)
    if n==8:
        body('cloth',-5,1,3,1,12,1,.21,'band')
        body('cloth',-4,11,3,7,1,1,.24,'band')
    if n==4:
        body('green',-4,-1,-3,8,3,6,.13,'band')
        body('dark',2,3,3,2,8,1,.2,'band',3)
    if n==1:
        for b,x in [('right_arm',-3),('left_arm',-1)]:box(b,'iron',x,-3,-2,4,2,4,.91,'rivets',3)
    # Piped shoulder and clasp distinguish fitted kit at the front and back.
    body('cloth',2,0,-3,2,4,6,.18,'band',2)
    body('brass',2,2,-4,2,2,1,.07,'rivets',3)
    for k,king in enumerate(('serenum','lunari','madera','anemosia','yew','shimaguni')):
        for i in range(3):
            y=[[5,5,5],[4,5,4],[5,4,5],[6,5,4],[4,5,6],[4,6,4]][k][i]
            box('right_arm','cloth',-3+i,y,-3,1,1,1,.06,when=king)
        # Local shoulder fastenings, picked out against the dyed cuff.
        fitting=['brass','iron','apron','linen','green','rust'][k]
        box('right_arm',fitting,-2,[6,4,5,5,5,5][k],-3.4,1,2 if k in (0,4) else 1,1,.08,when=king)
    im.save(out/f'role_{role}.png')
    (out/f'{role}.json').write_text('[\n'+',\n'.join('  '+json.dumps(p) for p in pieces)+'\n]\n')
# Original fallback skins. Two-pixel eyes, temple locks, shaded cheeks and neck.
for i in range(8):
    im=Image.new('RGBA',(64,64))
    skin=['d89c73','a76949','edbe96','804c37','c28660','e0a87e','955b40','ebba89'][i]
    hair=['432c26','211e26','a74c2a','302527','40312b','c98c47','32282a','827369'][i]
    for u,v,w,h,l,m in [(0,0,8,8,8,hair),(16,16,8,12,4,'slate'),(40,16,4,12,4,skin),(0,16,4,12,4,'boot')]:
        net(im,u,v,w,h,l,m)
    for x in range(8):
        for y in range(8):
            c=color(skin,-18 if x in (0,7) or y==7 else 0)
            if y<([3,2,2,1,1,1,2,3] if i%2 else [2,2,1,1,2,2,3,3])[x]:c=color(hair,12 if x in (2,3,6) else -6)
            if y==3 and x in (1,2,5,6):c=color(hair)
            if y==4 and x in (1,6):c=color('f6ead6')
            if y==4 and x in (2,5):c=color(['314040','3d5438','4e3326','385778'][i%4])
            if y==5 and x in (1,6):c=color(skin,-21)
            if i%3==0 and (y==7 or y==6 and x in (0,1,6,7)):c=color(hair,12)
            if y==6 and x in (3,4):c=color(skin,-55)
            im.putpixel((8+x,8+y),c)
            if y>=4 and x<3:
                for sx in (7-x,16+x):im.putpixel((sx,8+y),color(skin,-18))
    im.save(out/('soldier_default.png' if i==0 else f'person_{i}.png'))
