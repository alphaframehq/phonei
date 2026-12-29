"""Render a design-only board from Phonei's palette, layout and copy. Not device screenshots.
Run with Pillow + NumPy; no live device data, browser or network required.
"""
from PIL import Image, ImageDraw, ImageFont, ImageFilter
import numpy as np
import sys
from pathlib import Path

W,H=1540,1875
im=Image.new("RGB",(W,H),"#090c17")
d=ImageDraw.Draw(im)
ROOT=Path("/usr/share/fonts/truetype/dejavu")
def font(size,bold=False):
    return ImageFont.truetype(str(ROOT/("DejaVuSans-Bold.ttf" if bold else "DejaVuSans.ttf")),size)
def t(x,y,s,size,color,bold=False,anchor="lt"):
    d.text((x,y),s,font=font(size,bold),fill=color,anchor=anchor,spacing=4)
def rr(box,r,fill,stroke=None,width=1):
    d.rounded_rectangle(box,r,fill=fill,outline=stroke,width=width)
def wrap(x,y,s,size,color,width,bold=False,leading=4):
    f=font(size,bold);line="";rows=[]
    for word in s.split():
        n=(line+" "+word).strip()
        if d.textlength(n,font=f)>width and line: rows.append(line);line=word
        else:line=n
    if line:rows.append(line)
    for row in rows:
        t(x,y,row,size,color,bold);y+=size+leading
    return y
D=dict(bg="#0d1020",surface="#171c30",raised="#20273e",border="#303953",text="#f2f4ff",sub="#b4bfd7",primary="#b5b4ff",on="#171b3a",green="#9cebc9",device=("#afc7ff","#233451"),research=("#a5eadf","#193b3b"),auto=("#dcc1ff","#36294d"),voice=("#ffccaa","#3c2b2c"))
L=dict(bg="#f7f8fc",surface="#ffffff",raised="#eef1fa",border="#dce2ef",text="#182039",sub="#4d5b77",primary="#4248ba",on="#ffffff",green="#17694d",device=("#305bb5","#eaf1ff"),research=("#176c68","#e5f5f0"),auto=("#7950a8","#f2ebfb"),voice=("#955022","#ffeee5"))
def orb(cx,cy,r):
    n=int(r*3.4);yy,xx=np.mgrid[0:n,0:n];mid=n/2
    dist=np.sqrt((xx-mid)**2+(yy-mid)**2);halo=np.maximum(0,1-dist/(r*1.65))
    rgba=np.zeros((n,n,4),np.uint8);rgba[:,:,:3]=[115,112,255];rgba[:,:,3]=(halo**1.7*105).astype(np.uint8)
    grad=np.sqrt((xx-mid+r*.38)**2+(yy-mid+r*.46)**2)/(r*1.65)
    stops=np.array([0,.26,.56,.81,1]);colors=np.array([[240,239,255],[139,184,255],[98,105,236],[100,51,176],[20,24,59]])
    rgb=np.stack([np.interp(grad,stops,colors[:,i]) for i in range(3)],axis=2).astype(np.uint8)
    alpha=np.clip((r-dist)*2+1,0,1)
    sphere=np.dstack((rgb,(alpha*255).astype(np.uint8)))
    im.paste(Image.fromarray(rgba),(int(cx-mid),int(cy-mid)),Image.fromarray(rgba))
    im.paste(Image.fromarray(sphere),(int(cx-mid),int(cy-mid)),Image.fromarray(sphere))
    d.ellipse((cx-r,cy-r,cx+r,cy+r),outline="#a6b8ff",width=1)

PHONE_W=450;PHONE_H=782
def phone(x,y,label,title,p,home=False):
    t(x+3,y-29,label,16,"#c8cfe4",True)
    rr((x,y,x+PHONE_W,y+PHONE_H),34,p["bg"],p["border"],2)
    left=x+19;top=y+18
    rr((left,top,left+48,top+48),15,p["raised"])
    t(left+24,top+24,"☰" if home else "‹",25,p["text"],anchor="mm")
    t(left+60,top+24,title,20,p["text"],True,anchor="lm")
    if home:
        rr((x+PHONE_W-67,top,x+PHONE_W-19,top+48),15,p["raised"]);t(x+PHONE_W-43,top+24,"+",24,p["text"],anchor="mm")
    return left,y+84,PHONE_W-38
def button(x,y,w,label,p,primary=True,h=47):
    rr((x,y,x+w,y+h),14,p["primary"] if primary else p["raised"])
    t(x+w/2,y+h/2,label,15,p["on"] if primary else p["text"],True,anchor="mm")
def glyph(cx,cy,mark,color):
    if mark=="⌕":
        d.ellipse((cx-9,cy-10,cx+5,cy+4),outline=color,width=2);d.line((cx+4,cy+3,cx+10,cy+10),fill=color,width=2)
    elif mark=="⌖":
        d.ellipse((cx-8,cy-8,cx+8,cy+8),outline=color,width=2);d.ellipse((cx-2,cy-2,cx+2,cy+2),fill=color)
        for dx,dy in ((0,1),(0,-1),(1,0),(-1,0)):d.line((cx+dx*8,cy+dy*8,cx+dx*11,cy+dy*11),fill=color,width=2)
    elif mark=="wifi":
        for n in (9,6,3):d.arc((cx-n,cy-n,cx+n,cy+n),220,320,fill=color,width=2)
        d.ellipse((cx-1,cy+3,cx+1,cy+5),fill=color)
    elif mark=="bluetooth":
        d.line((cx-6,cy-6,cx+5,cy+5,cx,cy+10,cx,cy-10,cx+5,cy-5,cx-6,cy+6),fill=color,width=2)
    elif mark=="⌘":
        rr((cx-6,cy-10,cx+6,cy+10),3,None,color,2);d.line((cx-2,cy+6,cx+2,cy+6),fill=color,width=2)
    else:t(cx,cy,mark,20,color,anchor="mm")
def card(x,y,w,title,desc,symbol,tone,p,h=76):
    tint,wash=p[tone] if isinstance(p.get(tone),tuple) else (p["primary"],p["raised"])
    rr((x,y,x+w,y+h),19,p["surface"],p["border"],1)
    rr((x+13,y+(h-42)/2,x+55,y+(h+42)/2),13,wash)
    glyph(x+34,y+h/2,symbol,tint)
    t(x+68,y+16,title,15,p["text"],True)
    wrap(x+68,y+36,desc,12,p["sub"],w-102,leading=3)
    t(x+w-18,y+h/2,"›",23,p["sub"],anchor="mm")
def tile(x,y,w,h,title,desc,symbol,p):
    tint,wash=p["device"]
    rr((x,y,x+w,y+h),17,p["surface"],p["border"])
    rr((x+12,y+12,x+50,y+50),12,wash)
    glyph(x+31,y+31,symbol,tint)
    t(x+12,y+59,title,15,p["text"],True)
    wrap(x+12,y+80,desc,11,p["sub"],w-23,leading=2)
def composer(x,y,w,p,voice=False):
    t(x+4,y-18,"Listening for one command…" if voice else "Local commands ready · cloud needs setup",11,p["sub"])
    rr((x,y,x+w,y+155),22,p["surface"],p["border"])
    t(x+13,y+14,"Ask Phonei anything…" if not voice else "Transcript will appear here",15,p["sub"])
    if voice:
        for j,h in enumerate((10,21,29,17,34,23,12,20,8)):
            rr((x+w/2-36+j*9,y+48-h/2,x+w/2-32+j*9,y+48+h/2),2,p["voice"][0])
        button(x+12,y+91,w-24,"Stop listening",p,False,48)
    else:
        button(x+12,y+47,(w-32)/2,"Speak",p,False,47)
        button(x+20+(w-32)/2,y+47,(w-32)/2,"Hey Phonei",p,False,47)
        button(x+12,y+100,w-24,"Send ↑",p,True,47)
def info(x,y,w,text,p):
    rr((x,y,x+w,y+64),14,p["raised"])
    wrap(x+12,y+12,text,12,p["sub"],w-24,leading=4)

# Title
orb(69,66,22)
t(112,42,"Phonei",30,"#f2f4ff",True)
t(112,80,"Adaptive interface · design reference, not Android screenshots",15,"#b4bfd7")
# phone positions and labels
xs=[49,545,1041]; y1=151; y2=1031
# Home 
x=xs[0];p=D;lx,yy,w=phone(x,y1,"Home · dark","Phonei",p,True)
orb(x+PHONE_W/2,yy+74,48)
t(x+PHONE_W/2,yy+145,"Hey, how can I help?",27,p["text"],True,anchor="mt")
t(x+PHONE_W/2,yy+183,"Your personal AI agent",15,p["sub"],anchor="mt")
rr((x+174,yy+214,x+276,yy+245),15,p["raised"]);t(x+225,yy+230,"●  Ready",13,p["green"],anchor="mm")
for k,(title,desc,icon,tone) in enumerate([("Control my phone","Device controls and quick actions","⌘","device"),("Research anything","Search and read on your phone","⌕","research"),("Automate my tasks","Teach and review offline routines","↻","auto")]):
    card(lx,yy+259+k*78,w,title,desc,icon,tone,p,70)
composer(lx,y1+PHONE_H-170,w,p)
# Device
x=xs[1];p=D;lx,yy,w=phone(x,y1,"Phone control · dark","Control my phone",p)
t(lx,yy,"Quick controls",20,p["text"],True)
items=[("Wi-Fi","Android settings","wifi"),("Bluetooth","Android settings","bluetooth"),("Display","Screen settings","☼"),("Sound","Volume & sound","♪"),("Battery","Battery settings","▰"),("Storage","Storage settings","⌑")]
tw=(w-10)/2
for k,(title,desc,icon) in enumerate(items):
    tile(lx+(k%2)*(tw+10),yy+36+(k//2)*116,tw,106,title,desc,icon,p)
t(lx,yy+392,"Tools",20,p["text"],True)
for k,(title,desc,icon) in enumerate([("Alarm","Edit alarm time","◷"),("Timer","Edit duration","◴"),("Calculator","Open the app","▦"),("Camera","Open the app","◎")]):
    tile(lx+(k%2)*(tw+10),yy+425+(k//2)*112,tw,102,title,desc,icon,p)
# Settings
x=xs[2];p=L;lx,yy,w=phone(x,y1,"Settings · light","Settings",p)
t(lx,yy,"Phonei engines",19,p["text"],True)
settings=[("Voice & wake word","Microphone, voice and wake test","◉","voice"),("Adaptive language","Language, appearance and theme","A","primary"),("Intelligence router","Smart Auto · local first","✳","primary"),("Device engine","Device capabilities and diagnostics","⌘","device"),("Action engine","Learned routes and confirmations","↻","auto"),("Browser engine","Phone-side web and research","⌕","research")]
for k,(title,desc,icon,tone) in enumerate(settings):card(lx,yy+32+k*76,w,title,desc,icon,tone,p,67)
t(lx,yy+497,"Your data",19,p["text"],True)
card(lx,yy+530,w,"Memory & learning","Local chats and adaptive preferences","◇","primary",p,67)
card(lx,yy+606,w,"Permissions & privacy","Control access and stored data","✓","primary",p,67)
# Research
x=xs[0];p=L;lx,yy,w=phone(x,y2,"Research · light","Research anything",p)
rr((lx,yy,lx+w,yy+57),16,p["surface"],p["border"]);t(lx+13,yy+19,"What do you want to find?",15,p["sub"])
button(lx,yy+70,w,"Prepare search",p)
for k,(title,desc,icon) in enumerate([("Read a public page","HTTPS text preview on this phone","↗"),("Weather","Open weather search, not a live reading","☁"),("Directions","Open your maps app","⌖")]):
    card(lx,yy+132+k*94,w,title,desc,icon,"research",p,82)
info(lx,yy+424,w,"Pages and search requests use your phone connection. AI analysis requires a separate review.",p)
# Automation
x=xs[1];p=D;lx,yy,w=phone(x,y2,"Routines · dark","Automate my tasks",p)
button(lx,yy,w,"Teach a command",p)
t(lx,yy+70,"Your offline routines",20,p["text"],True)
t(lx,yy+105,"Sample saved routine for design review",13,p["sub"])
rr((lx,yy+139,lx+w,yy+403),20,p["surface"],p["border"])
t(lx+16,yy+157,"Focus mode",19,p["text"],True)
t(lx+16,yy+186,"2 reviewed steps · On device",13,p["sub"])
for j,st in enumerate(["Open Wi-Fi settings","Open calculator"]):
    y=yy+223+48*j;d.line((lx+15,y-10,lx+w-15,y-10),p["border"],width=1)
    rr((lx+16,y,lx+44,y+28),14,p["auto"][1]);t(lx+30,y+14,str(j+1),13,p["auto"][0],True,anchor="mm")
    t(lx+55,y+6,st,14,p["text"])
button(lx+15,yy+337,w-30,"Review routine",p)
button(lx,yy+417,w,"Manage learned routes",p,False)
info(lx,yy+482,w,"Each step is reviewed and its result confirmed before the next one begins.",p)
# Voice example
x=xs[2];p=D;lx,yy,w=phone(x,y2,"Voice · example state","Phonei",p,True)
orb(x+PHONE_W/2,yy+180,86)
t(x+PHONE_W/2,yy+302,"Listening…",30,p["text"],True,anchor="mt")
t(x+PHONE_W/2,yy+347,"Foreground voice session",16,p["sub"],anchor="mt")
rr((x+147,yy+381,x+303,yy+413),16,p["raised"]);t(x+225,yy+397,"Microphone active",13,p["green"],anchor="mm")
composer(lx,y2+PHONE_H-170,w,p,True)
t(49,H-32,"Design-only board · voice and saved-routine states are examples · no live device data",14,"#b4bfd7")
out=Path(sys.argv[1]) if len(sys.argv)>1 else Path("phonei-design-board.png")
im.save(out)
print(out,im.size)
