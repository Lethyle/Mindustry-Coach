"""Test only. Extract selected upstream v160.9 methods into a private fixed-tick context.
Run at repository root after fetching the pinned sources. Never modifies the game jar."""
from pathlib import Path
import re, hashlib
root=Path("runtime/engineAudit")
def src(name):
    return (root/(name+".java")).read_text(encoding="utf8")
def methods(name,*sigs):
    out=[]
    s=src(name)
    for sig in sigs:
        i=s.index(sig)
        start=s.rfind('\n',0,i)+1
        end=s.index('{',i)+1
        n=1
        while n:
            n+=(s[end]=='{')-(s[end]=='}')
            end+=1
        out.append(s[start:end])
    return '\n'.join(out)
def buffer(name,end):
    s=src(name)
    return s[s.index('public class '):s.index(end)]+'}\n'
drill=methods("Drill","void updateTile()")
drill=re.sub(r' *if\(Mathf.chanceDelta.*\n.*\n| *if\(wasVisible.*\n','\n',drill)
chunks={
"DRILL":drill,
"BELT":methods('Conveyor','void updateTile()','boolean pass(Item','boolean acceptItem(Building','void handleItem(Building','void add(int o)').replace('next.handleItem(this, item);','next.handleItem(this, item); count++;'),
"EDGE":methods('Edges','Tile getFacingEdge(Building','Tile getFacingEdge(Tile','Tile getFacingEdge(Block').replace('static Tile','Tile'),
"BASE":methods('BuildingComp','void offload(Item','boolean dump(Item','void incrementDump(int').replace('produced(item, 1);','').replace('self()', 'this'),
"BRIDGE":methods('ItemBridge','void checkIncoming()','void updateTile()','boolean acceptItem(Building','boolean checkAccept(Building','boolean linked(Building','boolean canDump(Building','boolean checkDump(Building')+methods('BufferedItemBridge','void updateTransport(Building','void doDump()'),
"BUFFERS":buffer('ItemBuffer','public void write')+buffer('DirectionalItemBuffer','public Item poll'),
"JUNCTION":methods('Junction','void updateTile()','void handleItem(Building','boolean acceptItem(Building'),
"GATE":methods('OverflowGate','boolean acceptItem(Building','void handleItem(Building','Building getTileTarget(').replace('@Nullable ','')
}
template=Path("tools/engine/PrivateNetwork.in").read_text()
for k,v in chunks.items():
    assert '$'+k in template
    template=template.replace('$'+k,v.replace('Time.time','tick').replace('Mathf.approachDelta','Mathf.approach').replace('Edges.getFacingEdge','getFacingEdge').replace('world.tile(','tiles.get(').replace('content.items()','all').replace('content.item(','all.get('))
template=template.replace('var allItems','Seq<Item> allItems').replace('var inc =','IntSeq inc =').replace('var facing','Tile facing')
assert not re.search(r'\b(Time\.|world\.tile|Vars\.|Mathf.chance|Effect\.at)',template)
(root/'PrivateNetwork.java').write_text(template,encoding='utf8')
for f in sorted(root.glob('*.java')):
    print(f.name,hashlib.sha256(f.read_bytes()).hexdigest())
