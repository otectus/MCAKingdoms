"""Generate commands for the disposable flat Gallery world."""
import json,sys
from pathlib import Path
roles='local_watch line_guard ranged_guard mounted_patrol scout_courier engineer medic_bearer quartermaster_carrier officer_standard'.split()
lands='serenum lunari madera anemosia yew shimaguni'.split()
def heraldry(land):
    data = json.loads((Path('src/main/resources/data/mcakingdoms/mcakingdoms/kingdoms') / (land+'.json')).read_text())
    heraldry = data['heraldry']
    primary = int(heraldry['color'][1:],16)
    shade = sum((((primary >> shift) & 255) * 55 // 100) << shift for shift in (0,8,16))
    second = data.get('metadata',{}).get('heraldry_secondary')
    return f"{primary},{int(second[1:],16) if second else shade},{heraldry['icon']}"
palettes = {land: heraldry(land) for land in lands}

def camera(z=12,y=66,x=.5,pitch=5):
    return dict(x=x,y=y,z=z,yaw=180,pitch=pitch)
steps=[dict(gui=False,fov=55,camera=camera(),delay=60),
       dict(commands=['gamerule doMobSpawning false','gamerule doDaylightCycle false','weather clear','time set 3500','fill -30 63 -20 30 63 24 grass_block','tp @e[tag=show] 0 -120 0'],delay=40)]
def row(tier=2,rot=0,land=0,n=9,depth=1):
    cmd=['tp @e[tag=show] 0 -120 0']
    for j in range(depth):
        for i in range(n):
            r=roles[i%9] if n!=6 else roles[1]
            king=lands[land if n!=6 else i]
            x=.5+(i-(n-1)/2)*1.55
            cmd.append(f'summon mcakingdoms:soldier {x} 64 {-2*j} {{RoleId:"mcakingdoms:{r}",Tier:{tier},NoAI:1b,Rotation:[{rot}f,0f],Tags:["show"],Uniform:"{r},{tier},mcakingdoms:{king},{palettes[king]}"}}')
    return cmd
steps.append(dict(commands=row(depth=5),shot='busy',delay=130))
steps.extend(dict(fps=True,delay=22) for i in range(10))
if 'before' not in sys.argv:
    for tier in (1,2,3):
        for angle in (0,90,180):
            steps.append(dict(commands=row(tier,angle),shot=f'tier-{tier}-{angle}',delay=45))
    steps.extend([dict(commands=row(n=6),shot='kingdoms',delay=40),dict(reload=True,delay=80),dict(shot='reloaded',delay=40)])
steps.append(dict(stop=True))
Path('build/native-review/control.json').write_text(json.dumps(steps))
