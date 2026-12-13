#!/usr/bin/env python3
"""Replay the same enhanced Babric/Knot driver probe with both JARs.
Run in a private temporary directory, using the previously verified cache.
The main build also runs the current probe with --station."""
from pathlib import Path
import tempfile,sys,os
root=Path(__file__).resolve().parents[1]
sys.path.insert(0,str(root))
import build as b

def probe(product):
    core=b.fetch_group("core",True)
    assets=b.fetch_group("linux_test",True)
    client=b.fetch("client.jar",b.PINS["client"],True)
    java=b.command("java");javac=b.command("javac")
    b.check_jdk(java,javac)
    with tempfile.TemporaryDirectory(dir=b.SCRATCH) as scratch:
        temp=Path(scratch).resolve()
        mapped=b.remap(java,javac,client,core,temp)
        cp=[mapped,core["lwjgl.jar"],core["bload.jar"],core["b-sponge-mixin.jar"]]
        classes=temp/'probeclasses';test=temp/'probe.jar'
        b.compile_java(javac,classes,[b.TEST/'java/resonate/probe/KnotProbe.java'],[product,*cp])
        b.jar(test,b.under(classes),b.under(b.TEST / "resources"))
        natives=temp/'natives'
        b.stage_natives(natives,[assets["lwjgl-native.jar"],assets["jinput-platform-2.0.5-natives-linux.jar"]])
        b.integration(java,temp/'run',client,core,assets,{},product,test,natives)
if __name__=="__main__":
    if len(sys.argv)!=2:sys.exit("python3 tools/driver_ab.py /path/to/resonate-0.1.3.jar")
    old=Path(sys.argv[1]).resolve();new=b.DIST/'resonate-0.2.0.jar'
    if not old.is_file() or b.digest(old)!='f245bc30769ac9d35570c8b8b769a128813f90b11b843a278eb121cd4bd071c5':
        sys.exit("Not the reference 0.1.3 jar")
    if not new.is_file():sys.exit("Run python3 build.py --test first")
    os.chdir(root)
    for jar in [old,new]:
        print(jar.name,b.digest(jar),flush=True)
        probe(jar)
