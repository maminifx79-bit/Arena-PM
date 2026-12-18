"""CI-only, public synthetic sentences. Never opens recordings from the app."""
import difflib
import gc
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

all_sets = {**sentences, **hard_sentences}
corpus = []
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


def eval_texts(outs):
    ce = ct = we = wt = 0
    for (_, _, _, text, _), out in zip(corpus, outs):
        ce += errors(norm(text), norm(out)); ct += len(norm(text))
        w1, w2 = wer(text, out); we += w1; wt += w2
    return 100.0 * ce / ct, ce, ct, 100.0 * we / wt, we, wt


def run_vosk_model(model_dir):
    m = vosk.Model(str(model_dir))
    details = []
    t0 = time.monotonic()
    for _, _, _, _, samples in corpus:
        r = vosk.KaldiRecognizer(m, 16000)
        r.SetWords(True)
        chunks, words = [], []
        for pos in range(0, len(samples), 1600):
            if r.AcceptWaveform(samples[pos:pos + 1600].tobytes()):
                obj = json.loads(r.Result())
                chunks.append(obj['text'])
                words.extend((w.get('word', ''), w.get('conf', 1.0)) for w in obj.get('result', []))
        obj = json.loads(r.FinalResult())
        chunks.append(obj['text'])
        words.extend((w.get('word', ''), w.get('conf', 1.0)) for w in obj.get('result', []))
        confs = [c for _, c in words]
        details.append((' '.join(chunks).strip(), min(confs, default=0.0), (sum(confs) / len(confs)) if confs else 0.0, words))
    dt = time.monotonic() - t0
    del m
    gc.collect()
    return details, dt


vosk.SetLogLevel(-1)
vosk_runs = {}
for label, root in [
    ('vosk_v3', next(Path().glob('vosk-model*'))),
    ('vosk_small_05', next((p for p in (Path('small-fa-0.5').glob('*') if Path('small-fa-0.5').exists() else []) if p.is_dir()), None)),
    ('vosk_full_05', next((p for p in (Path('full-fa-0.5').glob('*') if Path('full-fa-0.5').exists() else []) if p.is_dir()), None)),
]:
    if root is None:
        continue
    details, dt = run_vosk_model(root)
    outs = [d[0] for d in details]
    cer, ce, ct, wer_p, we, wt = eval_texts(outs)
    vosk_runs[label] = details
    print(f'::notice::MODEL {label}: CER={cer:.2f}% ({ce}/{ct}), WER={wer_p:.2f}% ({we}/{wt}), time={dt:.1f}s', flush=True)

shenava_runs = {}
for d in sorted(Path().glob('sherpa-onnx-nemo-ctc-fa-shenava-*')):
    m = next(d.glob('*.onnx'))
    family = 'pizeh' if 'pizeh' in d.name else ('rizeh' if 'rizeh' in d.name else 'koochik')
    tag = f"{family}_{'int8' if 'int8' in m.name else 'fp32'}"
    rec = so.OfflineRecognizer.from_nemo_ctc(str(m), str(d / 'tokens.txt'), num_threads=4)
    t0 = time.monotonic()
    outs = []
    for _, _, _, _, samples in corpus:
        s = rec.create_stream()
        s.accept_waveform(16000, samples.astype(np.float32) / 32768)
        rec.decode_stream(s)
        outs.append(s.result.text.strip())
    dt = time.monotonic() - t0
    del rec
    gc.collect()
    cer, ce, ct, wer_p, we, wt = eval_texts(outs)
    shenava_runs[tag] = outs
    print(f'::notice::MODEL {tag}: CER={cer:.2f}% ({ce}/{ct}), WER={wer_p:.2f}% ({we}/{wt}), time={dt:.1f}s', flush=True)


def word_hybrid(vosk_words, k_txt, thresh):
    v_tokens = [w for w, _ in vosk_words if w]
    v_confs = [c for w, c in vosk_words if w]
    k_tokens = [w for w in k_txt.split() if w]
    if not v_tokens:
        return k_txt
    if not k_tokens:
        return ' '.join(v_tokens)
    sm = difflib.SequenceMatcher(None, v_tokens, k_tokens)
    out = []
    for tag, i1, i2, j1, j2 in sm.get_opcodes():
        if tag == 'equal':
            out.extend(v_tokens[i1:i2])
        elif tag == 'insert':
            out.extend(k_tokens[j1:j2])
        elif tag == 'delete':
            for idx in range(i1, i2):
                if v_confs[idx] >= thresh:
                    out.append(v_tokens[idx])
        else:
            seg_conf = min(v_confs[i1:i2], default=0.0)
            out.extend(k_tokens[j1:j2] if seg_conf < thresh else v_tokens[i1:i2])
    return ' '.join(out)


hybrids = []
for v_name, v_details in vosk_runs.items():
    for s_name, k_outs in shenava_runs.items():
        for t in (0.75, 0.85):
            outs = [k if (mc < t and len(norm(k)) >= len(norm(vt)) * 0.7) else vt for (vt, mc, _, _), k in zip(v_details, k_outs)]
            cer, ce, ct, wer_p, we, wt = eval_texts(outs)
            hybrids.append(f'SENT({v_name}+{s_name}@{t})={cer:.2f}%/{wer_p:.2f}%')
        for t in (0.85, 0.92):
            outs = [word_hybrid(vw, k, t) for (_, _, _, vw), k in zip(v_details, k_outs)]
            cer, ce, ct, wer_p, we, wt = eval_texts(outs)
            hybrids.append(f'WORD({v_name}+{s_name}@{t})={cer:.2f}%/{wer_p:.2f}%')
print(f'::notice::HYBRIDS: {" | ".join(hybrids)}', flush=True)
