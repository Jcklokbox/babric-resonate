#!/usr/bin/env python3
"""Optional A/B lab. No Internet or audio device after build.py --test.
The legacy JAR is supplied locally, never fetched or shipped. The output WAV
contains only a synthetic chord and drone rendered by the two actual mixers.
"""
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
LEGACY='31dd0b222c9f25f0554215a5bea37bd7257bc5c03dbc094b2d1261335bbe44da'
def check(path,sha):
    if not path.is_file() or hashlib.sha256(path.read_bytes()).hexdigest()!=sha:
        sys.exit(f'Missing or unexpected file: {path}')
def run(*args):
    sp.run([str(x) for x in args],check=True)
def tone_wobble(x,f):
    y=x[:,0]
    p=np.abs(np.fft.rfft(y*np.hanning(len(y))))**2
    b=np.fft.rfftfreq(len(y),1/48000)
    return 10*np.log10(p[np.abs(b-f)>13].sum()/p.sum())
def band_power(x):
    y=signal.sosfiltfilt(signal.butter(4,(80,117),btype='bandpass',fs=48000,output='sos'),x,axis=0)
    return np.sum(y*y)
def read(folder,name):
    x=np.fromfile(Path(folder)/(name+'.pcm'),'<i2').reshape(-1,2).astype(float)
    return x
def test(folder):
    get=lambda name:read(folder,name)[4500:-4000]
    for motion in ('walk','near','jump','still'):
        v=[tone_wobble(get(f'{motion}-{f}-shift'),f) for f in (440,1000,1800,3200)]
        print('Movement',folder,motion,'energy outside ±13 Hz (dB rel. total), 440/1000/1800/3200 Hz:',*[round(float(x),2) for x in v])
    gains=[]
    for i in range(11):
        gain=10*np.log10(band_power(get(f'bass-{i}-2'))/band_power(get(f'bass-{i}-5')))
        gains.append(round(float(gain),2))
    print('Portal',folder,'80–117 Hz vs direct, 11 arrangements:',gains,'max=',max(gains))
def demo():
    # Identical gain within each pair, pauses and smooth edges. 24 kHz stereo.
    clips=[]
    for name in ('chord-walk','chord-jump','drone'):
        group=[signal.resample_poly(read(folder,name)[:144000],1,2,axis=0) for folder in ('old','new')]
        gain=5700/max(np.max(np.abs(x)) for x in group)
        for x in group:
            y=x*gain
            y[:1800]*=np.sin(np.linspace(0,np.pi/2,1800))[:,None]**2
            y[-8000:-4000]*=np.cos(np.linspace(0,np.pi/2,4000))[:,None]**2
            y[-4000:]=0
            clips.append(y)
    with wave.open(str(OUT/'Resonate-Motion-AB.wav'),'wb') as wav:
        wav.setparams((2,2,24000,0,'NONE','not compressed'))
        wav.writeframes(np.rint(np.concatenate(clips)).astype('<i2').tobytes())
def main():
    if len(sys.argv)!=2:sys.exit('python3 tools/compare.py /path/to/resonate-0.1.2.jar')
    previous=Path(sys.argv[1]).resolve();check(previous,LEGACY)
    current=OUT/'resonate-0.1.3.jar'
    if not current.is_file():sys.exit('First run python3 build.py --test')
    portal=ROOT/'.repro'/'deps'/'portal.ogg'
    check(portal,PINS['linux_test']['portal.ogg']['sha256'])
    with tempfile.TemporaryDirectory(dir=ROOT/'.repro') as work:
        os.chdir(work)
        run('ffmpeg','-nostdin','-v','error','-threads','1','-i',portal,'-ac','1','-ar','44100','-f','f32le','portal.f32')
        run('javac','-J-XX:ActiveProcessorCount=2','-proc:none','--release','17','-cp',previous,'-d','.',ROOT/'tools'/'ListeningLab.java')
        for folder,jar in [('old',previous),('new',current)]:
            run('java','-XX:ActiveProcessorCount=2','-Xmx224m','-cp','.'+os.pathsep+str(jar),'resonate.audio.ListeningLab',folder)
            test(folder)
        demo()
        os.chdir(ROOT)
if __name__=='__main__':main()

