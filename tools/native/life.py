from pathlib import Path
import json,sys
def cam(x=.5,z=12,y=66,p=5):
    return dict(x=x,y=y,z=z,yaw=180,pitch=p)
steps=[dict(gui=False,fov=55,camera=cam(),delay=80)]
if 'prime' in sys.argv:
    steps.append(dict(delay=80))
elif 'resume' not in sys.argv:
    steps.extend([dict(commands=['tp @e[tag=show] 0 -120 0','fill -30 62 -20 30 63 24 grass_block','gamerule doMobSpawning false','gamerule doDaylightCycle false','time set 3500','weather clear'],delay=55),
                  dict(duty='start',camera=cam(.5,8,65.5),shot='civilian',delay=25),
                  dict(duty='lease',delay=30),dict(duty='pose0',camera=cam(),shot='company',delay=45),
                  dict(duty='promote',delay=110),dict(duty='pose0',camera=cam(-5.7,3.4,65.5,8),shot='portrait',delay=32),
                  dict(duty='pose90',camera=cam(),shot='side',delay=30),dict(duty='pose180',shot='rear',delay=30),
                  dict(duty='walk',shot='march',delay=12),dict(duty='inspect',delay=25)])
else:
    steps.extend([dict(duty='pose0',shot='reload',delay=45),dict(duty='recall',delay=60),dict(duty='again',delay=45),
                  dict(duty='pose0',shot='redeployed',delay=35),dict(duty='wound',delay=30),dict(duty='release',delay=38),
                  dict(commands=['tp @e[type=mca:male_villager,tag=!bellmeadow_fixture,tag=!control_person] 20 64 -5', 'tp @e[type=mca:female_villager,tag=!bellmeadow_fixture,tag=!control_person] 20 64 -5'],delay=10),
                  dict(duty='after',commands=['execute as @e[tag=bellmeadow_fixture,limit=1] at @s rotated ~ 0 run tp @p ^ ^0 ^3 ~180 8'],shot='home',delay=6)])
steps.append(dict(stop=True))
Path('build/native-review/control.json').write_text(json.dumps(steps))
