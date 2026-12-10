import numpy as np, soundfile as sf, subprocess, glob, os, sys
from pystoi import stoi
D=sys.argv[1]; M="/home/user/hearbeam/app/src/main/assets/models/deepfilternet3.tgz"
DF="/home/user/hearbeam/native/hbdf/target/release/hbdf-cli"; RN="/home/user/tools/rnhost/rnhost"
def sisdr(ref,est):
    n=min(len(ref),len(est)); ref=ref[:n]; est=est[:n]
    a=np.dot(est,ref)/np.dot(ref,ref); t=a*ref; e=est-t
    return 10*np.log10(np.sum(t**2)/np.sum(e**2))
def lag(ref,est):
    n=min(len(ref),len(est),48000*4); r=np.fft.irfft(np.fft.rfft(est[:n],2*n)*np.conj(np.fft.rfft(ref[:n],2*n)))
    k=int(np.argmax(r)); return k if k<n else k-2*n
rows=[]
for f in sorted(glob.glob(f"{D}/noisy_*.wav")):
    tag=os.path.basename(f)[6:-4]; ref,_=sf.read(f"{D}/ref_{tag}.wav"); x,_=sf.read(f)
    subprocess.run([DF,M,f,f"{D}/df_{tag}.wav"],check=True,capture_output=True)
    subprocess.run([RN,f,f"{D}/rn_{tag}.wav"],check=True,capture_output=True)
    d,_=sf.read(f"{D}/df_{tag}.wav"); r,_=sf.read(f"{D}/rn_{tag}.wav")
    st=lambda y: stoi(ref[:len(y)],y,48000)
    rows.append((tag,sisdr(ref,x),sisdr(ref,r),sisdr(ref,d),st(x),st(r),st(d),lag(ref,r),lag(ref,d)))
print(f"{'case':14} {'SI-SDR in':>9} {'RNNoise':>8} {'DFN3':>8} | {'STOI in':>7} {'RN':>5} {'DFN3':>5} | lagRN lagDF")
for t in rows: print(f"{t[0]:14} {t[1]:9.1f} {t[2]:8.1f} {t[3]:8.1f} | {t[4]:7.2f} {t[5]:5.2f} {t[6]:5.2f} | {t[7]:5d} {t[8]:5d}")
a=np.array([t[1:7] for t in rows]); print("mean SI-SDR gain: RNNoise %+.1f dB, DFN3 %+.1f dB"%((a[:,1]-a[:,0]).mean(),(a[:,2]-a[:,0]).mean()))
print("mean STOI: in %.3f RN %.3f DFN3 %.3f"%(a[:,3].mean(),a[:,4].mean(),a[:,5].mean()))
