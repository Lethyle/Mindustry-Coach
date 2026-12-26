param([switch]$Matched)
$ErrorActionPreference="Stop"
$game="$HOME/Mindustry/Mindustry 160.9"
$env:Path="C:/Program Files/Java/jdk-17/bin;$env:Path"
$lab="$PWD/runtime/engineAudit/$([datetime]::Now.ToString('yyyyMMdd-HHmmss'))/caseLab"
New-Item -ItemType Directory -Force "$lab/mods","$lab/classes"|Out-Null
New-Item "$lab/AUDIT" -ItemType File|Out-Null
Copy-Item runtime/caseLab/fork.msav,runtime/caseLab/settings.bin $lab
Copy-Item runtime/caseLab/mods/probe.jar "$lab/mods"
$jar="$lab/mods/MindustryCoachDesktop.jar"
Copy-Item build/libs/MindustryCoachDesktop.jar $jar
python tools/engine/extract.py >"$lab/hashes.txt"
if($LASTEXITCODE){throw 'extract'}
javac --release 8 -cp "$game/jre/desktop.jar" -d "$lab/check8" runtime/engineAudit/PrivateNetwork.java
if($LASTEXITCODE){throw "Java 8 check"}
$q=Get-Content src/mod/planning/layout/RouteQuality.java -Raw
$q=$q.Replace("boolean assess(LayoutResult r, ProductionGraph.Builder graph) {","boolean assess(LayoutResult r, ProductionGraph.Builder graph) {if(AuditQuality.tracing!=Thread.currentThread())return original(r,graph);long t=System.nanoTime();boolean ok=original(r,graph);AuditQuality.log(r,ok,System.nanoTime()-t);return ok;} boolean original(LayoutResult r, ProductionGraph.Builder graph){")
$q=$q.Replace("gaps * .65f;","gaps * .65f; if(AuditQuality.experiment==Thread.currentThread() && graph==null)mod.mining.Audit.score(g,r,compression);")
$q|Set-Content "$lab/RouteQuality.java"
$extra=@()
if($Matched){
    $model=Get-Content src/mod/planning/layout/FlowEstimate.java -Raw
    $warm='int warm = Math.max(1800, (int) (belts.length / speed));'
    if(!$model.Contains($warm)){throw 'FlowEstimate changed'}
    $model.Replace($warm,'int warm = 1800;')|Set-Content "$lab/FlowEstimate.java"
    $extra+= "$lab/FlowEstimate.java"
}
javac @extra -cp "$game/jre/desktop.jar;$jar" -d "$lab/classes" "$lab/RouteQuality.java" tools/engine/Trial.java tools/engine/AuditQuality.java tools/engine/Audit.java runtime/engineAudit/PrivateNetwork.java tools/smoke/FlowProbe.java tools/engine/Probe.java
if($LASTEXITCODE){throw 'compile'}
jar uf $jar -C "$lab/classes" mod
if($LASTEXITCODE){throw 'jar'}
jar uf "$lab/mods/probe.jar" -C "$lab/classes" Probe.class
if($LASTEXITCODE){throw 'probe'}
$env:APPDATA=$lab
$env:MINDUSTRY_DATA_DIR=$lab
$lab
Start-Process "C:/Program Files/Java/jdk-17/bin/java.exe" -WindowStyle Hidden -WorkingDirectory $lab -ArgumentList "-jar `"$game/jre/desktop.jar`"" -RedirectStandardOutput "$lab/result.txt" -RedirectStandardError "$lab/err.txt" -PassThru|Select-Object Id
