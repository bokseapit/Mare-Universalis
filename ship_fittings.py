"""Generate vanilla baked ship fittings for 1.21.1. No renderer or external textures needed."""
from pathlib import Path
import json
root=Path(__file__).parent/'src/main/resources'
a=root/'assets/archipelago'
data=root/'data/archipelago'
def dump(f,obj):
    f.write_text(json.dumps(obj,ensure_ascii=False,indent=2 if 'lang' in f.parts else None)+'\n',encoding='utf8')
pieces=[]
dark='dark_oak_planks'
oak='stripped_oak_log'
gold='gold_block'
red='red_concrete'
brass='cut_copper'
iron='iron_block'
black='polished_blackstone'
rope='stripped_spruce_log'
canvas='white_wool'
light='shroomlight'
def cub(t,x,y,z,X,Y,Z):
    pieces.append({'from':[x,y,z],'to':[X,Y,Z],'faces':{f:{'texture':'#'+t} for f in ['north','south','east','west','up','down']}})
def make(k,title,en,items,count=1):
    v='archipelago:block/'+k
    textures={p['faces']['up']['texture'][1:] for p in pieces}
    dump(a/'blockstates'/f'{k}.json',{'variants':{'facing='+d:{'model':v,'y':90*i} for i,d in enumerate(['north','east','south','west'])}})
    dump(a/'models/block'/f'{k}.json',{'parent':'minecraft:block/block','textures':{'particle':'minecraft:block/spruce_planks',**{t:'minecraft:block/'+t for t in sorted(textures)}},'elements':pieces})
    dump(a/'models/item'/f'{k}.json',{'parent':v})
    for lang,name in [('zh_cn',title),('en_us',en)]:
        f=a/'lang'/f'{lang}.json'
        langmap=json.loads(f.read_text(encoding='utf8'))
        langmap['block.archipelago.'+k]=name
        dump(f,langmap)
    item='archipelago:'+k
    dump(data/'recipe'/f'navy_{k}.json',{'type':'minecraft:crafting_shapeless','category':'misc','ingredients':[{'item':'minecraft:'+it} for it in items.split()],'result':{'id':item,'count':count}})
    dump(data/'loot_table/blocks'/f'{k}.json',{'type':'minecraft:block','pools':[{'rolls':1,'entries':[{'type':'minecraft:item','name':item}],'conditions':[{'condition':'minecraft:survives_explosion'}]}]})
    pieces.clear()
for name,title,start,z,size,recipe in [('stay','斜桅索',0,12,4,'string string stick'),('splice','桅索下接',0,4,2,'string string oak_button'),('knot','桅索上接',8,16,2,'string string spruce_button')]:
    for i in range(size):
        cub(rope,6.9,start+i*4,z-i*2-3,9.1,start+i*4+4,z-i*2+1)
    make(name,title,name.title(),recipe,12)
for x in [0,14]:cub(rope,x,0,7,x+2,16,9)
for y in [2,10]:cub(oak,0,y,7,16,y+1.5,9)
make('ratline','绳梯网','Ratlines','stick string string stick',6)
cub(rope,0,7,14,16,9,16)
for x in [1,13]:cub(oak,x,6.5,13.5,x+1,9.5,16)
make('batten','竹帆骨','Sail batten','bamboo string stick',8)
cub(rope,7,0,7,9,16,9)
for z in [4,10]:cub(dark,3,3,z,13,13,z+2)
cub(gold,6,6,3,10,10,13)
for x in [4,11]:cub(oak,x,0,7,x+1,16,9)
make('pulley','双槽滑轮','Pulley','string oak_planks iron_nugget',4)
for j in [0,2.5,5]:
    for x in [1+j,13-j]:cub(rope,x,0,1+j,x+2,2.6,15-j)
    for z in [1+j,13-j]:cub(oak,1+j,0,z,15-j,2.4,z+2)
cub(rope,5,2,0,7,4,12)
make('coil','盘缆','Coiled line','string string string',4)
cub(black,6,0,6,10,26,10)
cub(dark,-3,15,5,19,19,11)
cub(black,-2,1,6,18,5,10)
for x in [-4,16]:cub(black,x,4,6,x+4,10,10)
for y in [13,20]:cub(brass,5,y,5,11,y+2,11)
make('anchor','包铜铁锚','Anchor','chain iron_ingot iron_ingot spruce_log')
cub(red,0,0,0,16,16,16)
for t,x,y,z in [(gold,0,3,-1),(canvas,2,4,-2),(black,5,4,-3)]:cub(t,x,y,z,16-x,16-y,0)
cub(canvas,6,9,-4,8,11,-3)
cub(black,1,14,-2,15,15,0)
make('prow_eye','镇潮船眼','Painted prow eye','red_dye gold_nugget dark_oak_planks',2)
cub(light,0,0,6,16,16,10)
for x in [0,3,7,11,15]:cub(dark,x,0,4,x+1,16,12)
for y in [0,3,12,15]:cub(dark,0,y,3,16,y+1,13)
for y in [4,11]:cub(gold,3,y,3,13,y+1,13)
make('lattice','鎏金格窗','Gilt lattice','lantern dark_oak_trapdoor gold_nugget',4)
for y,r in [(0,3),(5,5),(10,8)]:
    cub(red,8-r,y,9-r,8+r,y+4,16)
    cub(gold,8-r,y+4,9-r,8+r,y+5,16)
    cub(dark,6,y+1,7-r,10,y+4,16)
make('dougong','朱漆斗拱','Painted dougong','mangrove_planks stick gold_nugget',6)
cub(red,3,3,3,13,13,13)
for y in [2,12]:cub(gold,4,y,4,12,y+2,12)
for x in [4,8,11]:cub(light,x,4,2.8,x+.7,12,13.2)
cub(dark,7,0,7,9,16,9)
cub(gold,7,-3,7,9,2,9)
for x in [1,12]:cub(dark,x,0,3,x+3,13,13)
cub(red,1,4,3,15,16,13)
cub(canvas,2,5,2,14,15,14)
for x in [2,7,12]:
    for y in [5,14]:cub(gold,x,y,1,x+1,y+1,2)
cub(dark,0,1,2,16,3,14)
make('drum','水师战鼓','Signal drum','leather red_dye stick spruce_planks')
def desk():
    for x in [1,12]:
        for z in [1,12]:cub(dark,x,0,z,x+3,12,z+3)
    cub(rope,0,12,0,16,14,16)
desk()
cub('sandstone_top',1,14,1,15,15,15)
for x,z in [(2,7),(4,9),(6,12),(8,4),(10,6),(11,2)]:cub('prismarine',x,15,z,x+3,15.6,z+2)
for x in [3,11]:cub(red,x,15,8,x+1,18,9)
make('chart','水师沙盘','Campaign table','paper compass spruce_slab')
cub(dark,1,0,1,15,3,15)
cub(brass,7,3,7,9,18,9)
for v in [1,13]:
    cub(gold,v,6,7,v+2,17,9)
    cub(gold,7,6,v,9,17,v+2)
for y in [5,16]:
    cub(gold,2,y,7,14,y+2,9)
    cub(gold,7,y,2,9,y+2,14)
cub('lapis_block',5,8,5,11,14,11)
make('astrolabe','浑天仪','Armillary sphere','clock compass copper_ingot')
cub(rope,0,0,1,16,10,15)
cub(dark,0,10,2,16,13,14)
for x in [2,12]:cub(black,x,0,.7,x+2,14,15.3)
cub(gold,6,7,0,10,11,1)
make('sea_chest','包铁海箱','Sea coffer','chest iron_nugget gold_nugget',2)
for y in [1,13]:
    cub(dark,0,y,1,16,y+2,15)
    cub('cyan_wool',0,y+2,1,16,y+4,15)
    cub(canvas,0,y+4,1,4,y+5,15)
for x in [0,15]:cub(rope,x,0,0,x+1,19,2)
for z in [2,12]:cub(dark,1,0,z,15,3,z+2)
for x in [3,7,11]:
    cub(rope,x,0,7,x+2,21,9)
    cub(iron,x-1,18,6,x+3,24,10)
cub(gold,0,10,5,16,12,11)
make('arms_rack','长兵架','Pike stand','stick iron_ingot spruce_slab')
cub(dark,0,0,1,16,16,16)
cub(iron,0,3,0,16,13,1)
cub(iron,3,0,0,13,16,1)
cub('blue_wool',2,2,-1,14,14,0)
cub(gold,6,5,-2,10,11,-1)
make('round_shield','霜狼圆盾','Wolf shield','iron_nugget blue_wool spruce_planks',4)
cub(black,0,0,0,16,16,16)
cub(light,2,2,-1,14,14,0)
for x in [1,5,9,13]:cub(brass,x,1,-2,x+2,15,-1)
for y in [0,14]:cub(brass,0,y,-2,16,y+2,16)
make('boiler','铜栅炉膛','Boiler grille','furnace copper_ingot torch')
for x in [1,13]:cub(dark,x,0,6,x+2,16,10)
cub(rope,0,14,6,16,16,10)
cub(gold,5,6,5,11,14,11)
cub(gold,3,4,3,13,7,13)
cub(black,7,2,7,9,4,9)
make('ship_bell','报时船钟','Ship bell','gold_ingot stick spruce_slab')
cub(dark,1,0,-8,15,3,24)
for x in [0,14]:cub(rope,x,3,-8,x+2,8,24)
for z in [-8,22]:cub(oak,1,3,z,15,9,z+2)
for z in [-1,12]:cub(oak,1,5,z,15,7,z+4)
make('tender','舷边小艇','Deck tender','oak_boat stick rope'.replace('rope','string'))
for x in [0,13]:cub(dark,x,0,2,x+3,12,14)
cub(rope,2,4,4,14,12,12)
for x in [4,7,10]:cub(brass,x,3,3,x+1,13,13)
cub(gold,-1,7,7,17,9,9)
make('windlass','起货辘轳','Cargo windlass','stick copper_ingot spruce_log')
cub(dark,7,0,7,9,30,9)
cub(gold,0,26,7,16,28,9)
cub(red,1,5,6,15,26,7)
for y in [8,13,18,23]:cub(gold,3,y,5,13,y+1,6)
cub(gold,7,9,5,9,24,6)
make('standard','水师令旗','Signal standard','red_wool gold_nugget stick')
