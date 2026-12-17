"""CI-only, public synthetic sentences. Never opens recordings from the app."""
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

vosk.SetLogLevel(-1)
folder = next(Path().glob('vosk-model*'))
base_vosk = vosk.Model(str(folder))
config_file = folder / 'conf/model.conf'
config_file.write_text(config_file.read_text() + '\n--beam=13.0\n--lattice-beam=6.0\n--max-active=6000\n')
wide_vosk = vosk.Model(str(folder))

models = {}
for d in sorted(Path().glob('sherpa-onnx-nemo-ctc-fa-*/')):
    for m in sorted(d.glob('*.onnx')):
        tag = d.name.replace('sherpa-onnx-nemo-ctc-fa-', '').replace('-v1.0-non-streaming', '').replace('-2026-06-26', '')
        tag = f'{tag}-{"int8" if "int8" in m.name else "fp32"}'
        try:
            models[tag] = ('ctc', so.OfflineRecognizer.from_nemo_ctc(str(m), str(d / 'tokens.txt'), num_threads=4))
        except Exception as e:
            print(f'::notice::Skip {tag}: {e}')

whisper_sig = inspect.signature(so.OfflineRecognizer.from_whisper)
print('::notice::from_whisper params:', list(whisper_sig.parameters.keys()))
for d in sorted(Path().glob('sherpa-onnx-whisper-*/')):
    tokens = next(d.glob('*tokens.txt'), None)
    if tokens is None:
        continue
    encoders = sorted(d.glob('*encoder*.onnx'))
    for enc in encoders:
        suffix = '.int8.onnx' if enc.name.endswith('.int8.onnx') else '.onnx'
        dec_name = enc.name.replace('encoder', 'decoder')
        dec = d / dec_name
        if not dec.exists():
            continue
        quant = 'int8' if 'int8' in enc.name else 'fp32'
        short = d.name.replace('sherpa-onnx-', '')
        tag = f'{short}-{quant}'
        kwargs = dict(encoder=str(enc), decoder=str(dec), tokens=str(tokens), language='fa', task='transcribe', num_threads=4)
        if 'tail_paddings' in whisper_sig.parameters:
            kwargs['tail_paddings'] = 800
        try:
            models[tag] = ('whisper', so.OfflineRecognizer.from_whisper(**kwargs))
        except Exception as e:
            print(f'::notice::Skip {tag}: {e}')

print('::notice::Loaded models:', list(models.keys()))


def decode(name, samples):
    samples = np.pad(samples, (3200, 9600))
    if name in ('vosk_v3', 'vosk_wide'):
        r = vosk.KaldiRecognizer(wide_vosk if name == 'vosk_wide' else base_vosk, 16000)
        r.SetWords(True)
        chunks = []
        for pos in range(0, len(samples), 1600):
            if r.AcceptWaveform(samples[pos:pos + 1600].tobytes()):
                chunks.append(json.loads(r.Result())['text'])
        chunks.append(json.loads(r.FinalResult())['text'])
        return ' '.join(chunks).strip()
    kind, model = models[name]
    stream = model.create_stream()
    stream.accept_waveform(16000, samples.astype(np.float32) / 32768)
    model.decode_stream(stream)
    return stream.result.text.strip()


all_sets = {**sentences, **hard_sentences}
all_names = ['vosk_v3', 'vosk_wide', *models.keys()]
summary_totals = {n: [0, 0, 0, 0, 0.0] for n in all_names}  # char_err, char_tot, word_err, word_tot, sec

rng = np.random.default_rng(45)
for speaker, voice in voices():
    for kind, texts in all_sets.items():
        for noisy in (False, True):
            results = {n: [0, 0, 0, 0, 0.] for n in all_names}
            samples_row = []
            for idx, text in enumerate(texts):
                pcm = synthesize(text, voice, noisy, rng)
                row = [text]
                for name, stats in results.items():
                    start = time.monotonic()
                    out = decode(name, pcm)
                    dt = time.monotonic() - start
                    ce = errors(norm(text), norm(out))
                    ct = len(norm(text))
                    we, wt = wer(text, out)
                    stats[0] += ce
                    stats[1] += ct
                    stats[2] += we
                    stats[3] += wt
                    stats[4] += dt
                    summary_totals[name][0] += ce
                    summary_totals[name][1] += ct
                    summary_totals[name][2] += we
                    summary_totals[name][3] += wt
                    summary_totals[name][4] += dt
                    row.append(f'{name}={out}')
                if idx == 0:
                    samples_row = row
            compact = {n: f'C:{v[0]}/{v[1]} W:{v[2]}/{v[3]} {v[4]:.1f}s' for n, v in results.items()}
            print(f'SCORES {speaker.name} {kind} {"noise" if noisy else "clean"} {compact}')
            if speaker.name.endswith('ganji-medium-int8') and not noisy:
                print('::notice::SAMPLE', kind, ' | '.join(samples_row)[:1200])

for n, (ce, ct, we, wt, sec) in summary_totals.items():
    cer = (100.0 * ce / ct) if ct else 0.0
    wer_pct = (100.0 * we / wt) if wt else 0.0
    print(f'::notice::TOTAL {n}: CER={cer:.2f}% ({ce}/{ct}), WER={wer_pct:.2f}% ({we}/{wt}), time={sec:.1f}s')
