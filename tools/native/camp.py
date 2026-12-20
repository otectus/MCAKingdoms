"""Re-stage the saved nine-person company in the disposable Bellmeadow fixture."""
import json
from pathlib import Path
cmd=['effect clear @s','time set 3500','weather clear','gamerule doDaylightCycle false',
     'fill -11 61 -8 11 62 8 dirt','tp @e[tag=control_person] 20 64 3','fill -11 64 -8 11 74 8 air','fill -10 63 -6 10 63 6 coarse_dirt',
     'fill -9 64 -5 9 66 -5 spruce_log','fill -1 64 -5 1 66 -5 air',
     'fill -1 63 -6 1 63 7 dirt_path']
for x in range(-9,10):
    if abs(x)>1 and x%2==0:cmd.append(f'setblock {x} 67 -5 spruce_log')
    for z in range(-4,6):
        if abs(x)>1 and (x*7+z*3)%11<4:cmd.append(f'setblock {x} 63 {z} gravel')
for sign in (1,-1):
    for x in (3,4,5,6,7):
        cmd.append(f'setblock {sign*x} 64 3 mcakingdoms:field_barricade[facing=south]')
    cmd.extend([f'setblock {sign*6} 64 -3 campfire',f'setblock {sign*3} 64 -3 mcakingdoms:supply_depot[facing=south]',
                f'setblock {sign*7} 64 -3 hay_block',f'setblock {sign*7} 65 -3 hay_block',
                f'fill {sign*9} 64 -7 {sign*9} 69 -7 oak_log',f'fill {sign*9-2} 68 -8 {sign*9+2} 70 -6 oak_leaves[persistent=true]'])
cmd.extend(['setblock 0 64 -3 mcakingdoms:command_standard[facing=south]','setblock -2 64 -3 mcakingdoms:muster_post[facing=south]'])
def cam(x=.5,y=67.7,z=10,p=14):
    return dict(x=x,y=y,z=z,yaw=180,pitch=p)
steps=[dict(gui=False,commands=cmd,delay=65,camera=cam(),fov=58),
       dict(duty='pose0',shot='camp',delay=45),dict(camera=cam(-5.7,65.65,2.7,10),shot='watch',delay=28),
       dict(duty='pose180',camera=cam(.5,66,12,5),shot='camp-back',delay=45),
       dict(duty='pose0',camera=cam(.5,66,16,4),shot='distance',delay=36),
       dict(camera=cam(),commands=['time set 12900'],shot='dusk',delay=55),dict(stop=True)]
Path('build/native-review/control.json').write_text(json.dumps(steps))
