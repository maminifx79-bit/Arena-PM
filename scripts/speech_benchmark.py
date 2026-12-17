"""CI-only, public synthetic sentences. Never opens recordings from the app."""
import gc
import inspect
import json
import sys
import time
from pathlib import Path
import numpy as np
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

hard_sentences = {
    'hard_persian': [
        'فردا ساعت نه و نیم صبح برای پروژه بازاریابی گزارش فروش را آماده کنم',
        'لطفاً فاکتور خرید را تا پانزدهم آذر ماه پرداخت کن و رسیدش را بفرست',
        'در جلسه امروز تصمیم گرفتیم سرعت برنامه را بالا ببریم و باگ صفحه اول را رفع کنیم',
        'نکته اول اینکه پشتیبانی آفلاین باید کامل باشد نکته دوم ذخیره خودکار پیش نویس است',
        'می خواهم از فروشگاه دو کیلو برنج و پنجاه هزار تومان میوه بخرم',
        'آیا زمان تحویل نسخه نهایی برای مشتریان تغییر کرده است',
        'کار جدید را به بخش طراحی منتقل کن و اولویت آن را خیلی فوری بگذار',
        'یادداشت جلسه مدیران بررسی بودجه سه ماهه اول و برنامه ریزی استخدام نیرو',
    ]
}


def errors(a, b):
    row = list(range(len(b) + 1))
    for i, x in enumerate(a):
        new = [i + 1]
        for j, y in enumerate(b):
            new.append(min(new[-1] + 1, row[j + 1] + 1, row[j] + (x != y)))
        row = new
    return row[-1]


def norm(s):
    s = s.translate(str.maketrans('يكةأإآ', 'یکهااا'))
    return ''.join(c for c in s if c.isalnum())


def wer(ref_s, hyp_s):
    def tok(s):
        s = s.translate(str.maketrans('يكةأإآ\u200c', 'یکهااا '))
        cleaned = ''.join(c if (c.isalnum() or c.isspace()) else ' ' for c in s)
        return [w for w in cleaned.split() if w]
    a, b = tok(ref_s), tok(hyp_s)
    return errors(a, b), len(a)


def synthesize(text, voice, noisy, rng):
    config = so.GenerationConfig()
    config.speed = 1.12 if noisy else 1.
    config.phoneme_codepoints = [[ord(c) for c in sent] for sent in phonemize_espeak(text, "fa")]
    audio = voice.generate("", config)
    x = np.array(audio.samples)
    assert len(x) > 5000
    x = np.interp(np.arange(0, len(x), audio.sample_rate / 16000), np.arange(len(x)), x)
    if noisy:
        x += rng.normal(0, np.std(x) * 0.1, len(x))
    pcm = (np.clip(x, -1, 1) * 32767).astype('<i2')
    return pcm


def voices():
    for speaker in sorted(Path().glob('vits-*/')):
        voice = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(vits=so.OfflineTtsVitsModelConfig(
            model=str(next(speaker.glob('*.onnx'))), tokens=str(speaker / 'tokens.txt'),
            data_dir=str(speaker / 'espeak-ng-data')), num_threads=2)))
        yield speaker, voice


if len(sys.argv) in (2, 3):
    if len(sys.argv) == 3:
        sentences = {}
        for case in Path(sys.argv[2]).read_text().splitlines():
            kind, spoken, expected = case.split('\t')
            sentences.setdefault(kind, []).append(spoken)
    dest = Path(sys.argv[1])
    dest.mkdir(parents=True, exist_ok=True)
    rng = np.random.default_rng(52)
    with (dest / 'index.tsv').open('w') as index:
        for speaker, voice in voices():
            for kind, texts in sentences.items():
                for noisy in (False, True):
                    for i, text in enumerate(texts):
                        file = f'{kind}-{int(noisy)}-{i}.pcm'
                        synthesize(text, voice, noisy, rng).tofile(dest / file)
                        print(file, kind, 'noise' if noisy else 'clean', text, sep='\t', file=index)
    sys.exit(0)

# Pre-synthesize corpus once and free TTS voices so only one ASR model lives in RAM at a time.
all_sets = {**sentences, **hard_sentences}
corpus = []  # (speaker_name, kind, noisy_label, text, padded_pcm)
rng = np.random.default_rng(45)
for speaker, voice in voices():
    for kind, texts in all_sets.items():
        for noisy in (False, True):
            label = 'noise' if noisy else 'clean'
            for text in texts:
                pcm = np.pad(synthesize(text, voice, noisy, rng), (3200, 9600))
                corpus.append((speaker.name, kind, label, text, pcm))
    del voice
gc.collect()
print(f'::notice::Synthesized {len(corpus)} paired Persian utterances', flush=True)


def evaluate_model(name, decode_fn):
    by_cond = {}
    tot = [0, 0, 0, 0, 0.0]
    samples = {}
    for spk, kind, label, text, pcm in corpus:
        t0 = time.monotonic()
        out = decode_fn(pcm)
        dt = time.monotonic() - t0
        ce = errors(norm(text), norm(out))
        ct = len(norm(text))
        we, wt = wer(text, out)
        bucket = by_cond.setdefault((spk, kind, label), [0, 0, 0, 0, 0.0])
        bucket[0] += ce; bucket[1] += ct; bucket[2] += we; bucket[3] += wt; bucket[4] += dt
        tot[0] += ce; tot[1] += ct; tot[2] += we; tot[3] += wt; tot[4] += dt
        if spk.endswith('ganji-medium-int8') and label == 'clean' and kind not in samples:
            samples[kind] = f'{text} => {out}'
    cer = 100.0 * tot[0] / tot[1]
    wer_pct = 100.0 * tot[2] / tot[3]
    cond_str = ' | '.join(
        f'{k[1]}/{k[2]}({k[0].split("-")[2]}):{v[0]}/{v[1]}'
        for k, v in sorted(by_cond.items())
    )
    print(f'SCORES {name}: {cond_str}', flush=True)
    print(f'::notice::MODEL {name}: CER={cer:.2f}% ({tot[0]}/{tot[1]}), WER={wer_pct:.2f}% ({tot[2]}/{tot[3]}), time={tot[4]:.1f}s | ex: {samples.get("hard_persian", "")[:220]}', flush=True)


vosk.SetLogLevel(-1)
folder = next(Path().glob('vosk-model*'))
base_vosk = vosk.Model(str(folder))


def run_vosk(model):
    def _dec(samples):
        r = vosk.KaldiRecognizer(model, 16000)
        r.SetWords(True)
        chunks = []
        for pos in range(0, len(samples), 1600):
            if r.AcceptWaveform(samples[pos:pos + 1600].tobytes()):
                chunks.append(json.loads(r.Result())['text'])
        chunks.append(json.loads(r.FinalResult())['text'])
        return ' '.join(chunks).strip()
    return _dec


evaluate_model('vosk_v3', run_vosk(base_vosk))
del base_vosk
gc.collect()

for d in sorted(Path().glob('sherpa-onnx-nemo-ctc-fa-*/')):
    for m in sorted(d.glob('*.onnx')):
        tag = d.name.replace('sherpa-onnx-nemo-ctc-fa-', '').replace('-v1.0-non-streaming', '').replace('-2026-06-26', '')
        tag = f'{tag}-{"int8" if "int8" in m.name else "fp32"}'
        rec = so.OfflineRecognizer.from_nemo_ctc(str(m), str(d / 'tokens.txt'), num_threads=4)
        def _dec_so(samples, model=rec):
            s = model.create_stream()
            s.accept_waveform(16000, samples.astype(np.float32) / 32768)
            model.decode_stream(s)
            return s.result.text.strip()
        evaluate_model(tag, _dec_so)
        del rec
        gc.collect()

whisper_sig = inspect.signature(so.OfflineRecognizer.from_whisper)
for d in sorted(Path().glob('sherpa-onnx-whisper-*/')):
    tokens = next(d.glob('*tokens.txt'), None)
    if tokens is None:
        continue
    # Evaluate int8 variants (mobile-viable) and base fp32; skip slow >1GB fp32 encoders if int8 exists for small/turbo.
    encoders = sorted(d.glob('*encoder*.onnx'))
    for enc in encoders:
        is_int8 = 'int8' in enc.name
        if not is_int8 and d.name != 'sherpa-onnx-whisper-base' and any('int8' in e.name for e in encoders):
            continue
        dec = d / enc.name.replace('encoder', 'decoder')
        if not dec.exists():
            continue
        quant = 'int8' if is_int8 else 'fp32'
        tag = f'{d.name.replace("sherpa-onnx-", "")}-{quant}'
        kwargs = dict(encoder=str(enc), decoder=str(dec), tokens=str(tokens), language='fa', task='transcribe', num_threads=4)
        if 'tail_paddings' in whisper_sig.parameters:
            kwargs['tail_paddings'] = 800
        rec = so.OfflineRecognizer.from_whisper(**kwargs)
        def _dec_w(samples, model=rec):
            s = model.create_stream()
            s.accept_waveform(16000, samples.astype(np.float32) / 32768)
            model.decode_stream(s)
            return s.result.text.strip()
        evaluate_model(tag, _dec_w)
        del rec
        gc.collect()
