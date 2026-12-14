"""CI-only, public synthetic sentences. Never opens recordings from the app."""
import json
import time
from pathlib import Path
import numpy as np
import onnx
import sherpa_onnx as so
import vosk
from piper_phonemize import phonemize_espeak

sentences = {
    'tasks': [
        'پروژه باران فردا ساعت هشت صبح جلسه دارم',
        'برای پروژه آسمان به سارا زنگ بزنم',
        'پروژه کاری گزارش مالی شرکت را برای مدیر بفرستم',
        'برای خانه شیر و نان بخرم بعدش با علی تماس بگیرم',
        'هر شنبه و دوشنبه ساعت پنج عصر ورزش کنم',
        'سه روز دیگه قرارداد را بررسی کنم',
        'پانزده دقیقه دیگه به من یادآوری کن',
        'موعد تحویل گزارش را بنداز برای فردا',
        'یک ساعت قبل از جلسه به من خبر بده',
        'پروژه طراحی سایت بخش فروش عکس محصول را عوض کنم',
    ],
    'notes': [
        'امروز در جلسه درباره کیفیت محصولات و نیاز مشتری صحبت کردیم',
        'به نظر من بهتر است اول نیازهای اصلی کاربران را پیدا کنیم',
        'قرار شد نسخه جدید تا پایان هفته آماده شود',
        'برای سفر به شمال باید از قبل بلیط تهیه کنیم',
        'اگر امروز وقت داشتی ویرگول به من خبر بده پایان جمله',
        'یادداشت جلسه خط جدید بررسی هزینه های ماه آینده',
        'چرا قیمت مواد اولیه بالا رفته است علامت سوال',
        'وقتی به خانه رسیدم هوا تاریک شده بود',
        'در این مرحله خیلی خیلی مهم است که عجله نکنیم',
        'این یک آزمایش برای بررسی دقت تشخیص گفتار فارسی است',
    ]
}


def errors(a, b):
    row = list(range(len(b)+1))
    for i, x in enumerate(a):
        new = [i+1]
        for j, y in enumerate(b):
            new.append(min(new[-1]+1,row[j+1]+1,row[j]+(x != y)))
        row = new
    return row[-1]


def norm(s):
    return ''.join(c for c in s.translate(str.maketrans('يك','یک')) if c.isalnum())


def synthesize(text,voice,noisy,rng):
    config = so.GenerationConfig()
    config.speed = 1.12 if noisy else 1.
    config.phoneme_codepoints = [[ord(c) for c in sent] for sent in phonemize_espeak(text,"fa")]
    audio = voice.generate("",config)
    x = np.array(audio.samples)
    assert len(x) > 5000
    x = np.interp(np.arange(0,len(x),audio.sample_rate/16000),np.arange(len(x)),x)
    if noisy:
        x += rng.normal(0,np.std(x)*0.1,len(x))
    pcm = (np.clip(x,-1,1)*32767).astype('<i2')
    return pcm


def voices():
    for speaker in sorted(Path().glob('vits-*/')):
        voice = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(vits=so.OfflineTtsVitsModelConfig(
            model=str(next(speaker.glob('*.onnx'))), tokens=str(speaker/'tokens.txt'),data_dir=str(speaker/'espeak-ng-data')),num_threads=2)))
        yield speaker,voice


import sys
if len(sys.argv) in (2,3):
    if len(sys.argv) == 3:
        sentences = {}
        for case in Path(sys.argv[2]).read_text().splitlines():
            kind,spoken,expected = case.split('\t')
            sentences.setdefault(kind,[]).append(spoken)
    dest = Path(sys.argv[1])
    dest.mkdir(parents=True,exist_ok=True)
    rng = np.random.default_rng(52)
    with (dest/'index.tsv').open('w') as index:
        for speaker,voice in voices():
            for kind,texts in sentences.items():
                for noisy in (False,True):
                    for i,text in enumerate(texts):
                        file = f'{kind}-{int(noisy)}-{i}.pcm'
                        synthesize(text,voice,noisy,rng).tofile(dest/file)
                        print(file,kind,'noise' if noisy else 'clean',text,sep='\t',file=index)
    sys.exit(0)

vosk.SetLogLevel(-1)
folder = next(Path().glob('vosk-model*'))
base = vosk.Model(str(folder))
config_file = folder/'conf/model.conf'
print('::notice::' + config_file.read_text().replace('\n',' '))
config_file.write_text(config_file.read_text() + '\n--beam=13.0\n--lattice-beam=6.0\n--max-active=6000\n')
wide = vosk.Model(str(folder))
models = {}
for d in sorted(Path().glob('sherpa-*/')):
    model = next(d.glob('*.onnx'))
    info = onnx.load(model)
    print('::notice::',d.name,info.graph.input[0].type.tensor_type.shape.dim[1].dim_value,[(p.key,p.value[:45]) for p in info.metadata_props][:14])
    del info
    models[d.name.split('shenava-')[1].split('-')[0]] = so.OfflineRecognizer.from_nemo_ctc(str(model),str(d/'tokens.txt'),num_threads=2)


def decode(name, samples):
    if name != 'v3':
        samples = np.pad(samples,(3200,9600))
    if name in ('v3','pad','wide'):
        r = vosk.KaldiRecognizer(wide if name == 'wide' else base,16000)
        r.SetWords(True)
        chunks = []
        for pos in range(0,len(samples),1600):
            if r.AcceptWaveform(samples[pos:pos+1600].tobytes()):
                chunks.append(json.loads(r.Result())['text'])
        chunks.append(json.loads(r.FinalResult())['text'])
        return ' '.join(chunks).strip()
    model = models[name]
    stream = model.create_stream()
    stream.accept_waveform(16000,samples.astype(np.float32)/32768)
    model.decode_stream(stream)
    return stream.result.text.strip()


rng = np.random.default_rng(45)
for speaker,voice in voices():
    for kind, texts in sentences.items():
        for noisy in (False,True):
            results = {n:[0,0,0.] for n in ['v3','pad','wide',*models]}
            for idx, text in enumerate(texts):
                pcm = synthesize(text,voice,noisy,rng)
                row = [text]
                for name, stats in results.items():
                    start = time.monotonic()
                    out = decode(name,pcm)
                    stats[2] += time.monotonic()-start
                    stats[0] += errors(norm(text),norm(out))
                    stats[1] += len(norm(text))
                    row.append(out)
                print('::notice::' if idx == 0 else '', ' | '.join(row))
            print('SCORES',speaker.name,kind,'noise' if noisy else 'clean',results)
