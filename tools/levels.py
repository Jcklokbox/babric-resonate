#!/usr/bin/env python3
"""Measure the shipped MHR and separate dry, mirror and diffuse contributions.
Run after build.py --test; needs a JDK 17, FFmpeg and the local reference JAR.
No game audio is written outside the temporary directory."""
import cmath
import math
from pathlib import Path
import os
import subprocess as sp
import sys
import tempfile

ROOT=Path(__file__).resolve().parents[1]
sys.path.insert(0,str(ROOT))
import build as b


def profile():
    raw=(b.MAIN/'resources'/'Resonate.mhr').read_bytes()
    if raw[:8]!=b'MinPHR03' or raw[12]!=0 or raw[13]!=64 or raw[14]!=1:
        raise ValueError('This measurement is for the built-in profile only')
    rows=raw[17]
    points=sum(raw[18:18+rows])
    coeff=lambda i:int.from_bytes(raw[i:i+3],'little',signed=True)/8388608
    fir=[]
    for p in range(points):
        off=18+rows+p*64*3
        fir.append([coeff(off+3*i) for i in range(64)])
    # Single-channel MHR stores the other ear by azimuth mirroring. Average
    # raw taps over the actual stored directions before fractional delay.
    for f in (0,100,200,400,1000,1800,3000,6000):
        rot=[cmath.exp(-2j*math.pi*f*i/48000) for i in range(64)]
        e=2*sum(abs(sum(a*z for a,z in zip(ir,rot)))**2 for ir in fir)/points
        print(f'PROFILE {points} positions, {f:4} Hz: {10*math.log10(e):+.2f} dB',flush=True)


def main():
    if len(sys.argv)!=2:
        sys.exit('python3 tools/levels.py /path/to/resonate-0.2.0.jar')
    previous=Path(sys.argv[1]).resolve()
    if b.digest(previous)!='c57b1c9c8a430c16015070296f7db1b1f61be434926ce4b81a558ac762b85fe7':
        sys.exit('Unexpected 0.2.0 jar')
    current=b.DIST/'resonate-0.2.1.jar'
    if not current.is_file():
        sys.exit('First run python3 build.py --test')
    portal=b.fetch('portal.ogg',b.PINS['linux_test']['portal.ogg'],True)
    java,javac=b.command('java'),b.command('javac')
    b.check_jdk(java,javac)
    profile()
    with tempfile.TemporaryDirectory(dir=b.SCRATCH) as scratch:
        temp=Path(scratch).resolve()
        sp.run(['ffmpeg','-nostdin','-v','error','-threads','1','-i',str(portal),'-ac','1','-ar','44100',
                '-f','f32le','portal.f32'],cwd=temp,check=True)
        b.compile_java(javac,temp/'tests',[b.TOOLS/'LevelLab.java'],[previous])
        for jar in [previous,current]:
            print(jar.name,b.digest(jar),flush=True)
            sp.run([java,'-XX:ActiveProcessorCount=2','-cp',str(temp/'tests')+os.pathsep+str(jar),
                    'resonate.audio.LevelLab'],cwd=temp,env=b.java_env(),check=True)


if __name__=='__main__':
    main()
