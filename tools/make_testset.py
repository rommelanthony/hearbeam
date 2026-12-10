import numpy as np, soundfile as sf, subprocess, sys, os
out = sys.argv[1]; sr = 48000; rng = np.random.default_rng(7)
text = ("The lecture today covers the basics of signal processing. "
        "Please keep your phones on silent and take notes as we go. "
        "We will start with sampling, then move on to filters and noise.")
subprocess.run(["espeak-ng","-v","en-us","-s","150","-w",f"{out}/tts.wav",text],check=True)
subprocess.run(["sox",f"{out}/tts.wav","-r",str(sr),"-c","1","-b","16",f"{out}/clean.wav"],check=True)
clean,_ = sf.read(f"{out}/clean.wav"); n=len(clean)
def pink(n):
    w=rng.standard_normal(n); f=np.fft.rfft(w); k=np.arange(len(f)); k[0]=1
    return np.fft.irfft(f/np.sqrt(k),n)
def brown(n):
    b=np.cumsum(rng.standard_normal(n)); b-=np.convolve(b,np.ones(4801)/4801,'same'); return b
def fan(n):
    t=np.arange(n)/sr; return 0.6*np.sin(2*np.pi*120*t)+0.3*np.sin(2*np.pi*240*t)+pink(n)*0.5
def keyboard(n):
    x=np.zeros(n); 
    for p in rng.integers(0,n-400,size=int(n/sr*8)):
        x[p:p+400]+=rng.standard_normal(400)*np.exp(-np.arange(400)/60)
    return x+0.05*rng.standard_normal(n)
noises={"pink":pink,"traffic":brown,"fan":fan,"keyboard":keyboard,"white":lambda n:rng.standard_normal(n)}
for name,fn in noises.items():
    for snr in (0,5):
        nz=fn(n); nz*=np.sqrt(np.mean(clean**2)/np.mean(nz**2))/10**(snr/20)
        mix=clean+nz; pk=np.max(np.abs(mix)); g=0.9/pk if pk>0.9 else 1
        sf.write(f"{out}/noisy_{name}_{snr}dB.wav",mix*g,sr,subtype="PCM_16")
        sf.write(f"{out}/ref_{name}_{snr}dB.wav",clean*g,sr,subtype="PCM_16")
print("done",n/sr,"s")
