#!/usr/bin/env python3
"""Compare the released JAR and a new build on the same scenes. The shared
WAV contains only a synthetic chord, never Mojang assets. Run after --test."""
import hashlib
import json
import os
from pathlib import Path
import subprocess as sp
import sys
import tempfile
import wave
import numpy as np
from scipy import signal

ROOT=Path(__file__).resolve().parents[1]
OUT=ROOT/'build'/'dist'
PINS=json.loads((ROOT/'tools'/'dependencies.json').read_text(encoding='utf-8'))
LEGACY='f245bc30769ac9d35570c8b8b769a128813f90b11b843a278eb121cd4bd071c5'
def check(path,sha):
    if not path.is_file() or hashlib.sha256(path.read_bytes()).hexdigest()!=sha:
        sys.exit(f'Missing or unexpected file: {path}')
def run(*args):
    sp.run([str(x) for x in args],check=True)
def tone_wobble(x,f):
    x=x[38400:]  # identical 0.8 s warmup and 3.2 s Hann analysis to WorldMotionTest
    p=np.abs(np.fft.rfft(x*np.hanning(len(x))[:,None],axis=0))**2
    b=np.fft.rfftfreq(len(x),1/48000)
    return 10*np.log10(p[np.abs(b-f)>13].sum()/p.sum())
def band_power(x):
    y=signal.sosfiltfilt(signal.butter(4,(80,117),btype='bandpass',fs=48000,output='sos'),x,axis=0)
    return np.sum(y*y)
def read(folder,name):
    return np.fromfile(Path(folder)/(name+'.pcm'),'<i2').reshape(-1,2).astype(float)
def test(folder):
    for room in ('room','floor','ceiling','direct','late','early'):
        for motion in ('jump','walk','still'):
            v=[tone_wobble(read(folder,f'{room}-{motion}-{f}'),f) for f in (440,1000,1800,3200)]
            print('FFT',folder,room,motion,'outside +/-13 Hz (dB rel. total), 440/1000/1800/3200 Hz:',*[round(float(x),2) for x in v])
    gains=[]
    for i in range(11):
        get=lambda mode:read(folder,f'bass-{i}-{mode}')[4500:-4000]
        gains.append(round(float(10*np.log10(band_power(get(2))/band_power(get(5)))),2))
    print('Portal',folder,'80–117 Hz vs direct, 11 arrangements:',gains,'max=',max(gains))
def demo():
    # One common scale per pair, same chord, head path, event and room.
    clips=[]
    for name in ('room-jump-0','room-walk-0','floor-jump-0'):
        group=[signal.resample_poly(read(folder,name),1,2,axis=0) for folder in ('old','new')]
        gain=6800/max(np.max(np.abs(x)) for x in group)
        for x in group:
            y=x*gain
            y[:800]*=np.sin(np.linspace(0,np.pi/2,800))[:,None]**2
            y[-8000:-4000]*=np.cos(np.linspace(0,np.pi/2,4000))[:,None]**2
            y[-4000:]=0
            clips.append(y)
    with wave.open(str(OUT/'Resonate-World-AB.wav'),'wb') as wav:
        wav.setparams((2,2,24000,0,'NONE','not compressed'))
        wav.writeframes(np.rint(np.concatenate(clips)).astype('<i2').tobytes())
def main():
    if len(sys.argv)!=2:sys.exit('python3 tools/compare.py /path/to/resonate-0.1.3.jar')
    previous=Path(sys.argv[1]).resolve();check(previous,LEGACY)
    current=OUT/'resonate-0.2.0.jar'
    if not current.is_file():sys.exit('First run python3 build.py --test')
    portal=ROOT/'.repro'/'deps'/'portal.ogg'
    check(portal,PINS['linux_test']['portal.ogg']['sha256'])
    with tempfile.TemporaryDirectory(dir=ROOT/'.repro') as work:
        os.chdir(work)
        run('ffmpeg','-nostdin','-v','error','-threads','1','-i',portal,'-ac','1','-ar','44100','-f','f32le','portal.f32')
        tests=ROOT/'src'/'test'/'java'/'resonate'/'audio'
        run('javac','-J-XX:ActiveProcessorCount=2','-proc:none','--release','17','-cp',previous,'-d','.',
            ROOT/'tools'/'ListeningLab.java',tests/'WorldMotionTest.java',tests/'FieldAudioTest.java')
        for folder,jar in [('old',previous),('new',current)]:
            print('Reference' if folder=='old' else 'Candidate',flush=True)
            Path(folder).mkdir()
            java=['java','-XX:ActiveProcessorCount=2','-Xmx224m','-cp','.'+os.pathsep+str(jar)]
            if folder=='old':java.append('-Dresonate.reportOnly=true')
            run(*java,'-Dresonate.pcm='+folder,'resonate.audio.WorldMotionTest')
            run(*java,'resonate.audio.FieldAudioTest')
            run(*java,'resonate.audio.ListeningLab',folder)
            test(folder)
        demo()
        os.chdir(ROOT)
if __name__=='__main__':main()
