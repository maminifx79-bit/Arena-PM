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
print(f'::notice::Synthesized {len(corpus)} paired Persian utterances', flush=True)


def evaluate_model(name, decode_fn):
    by_cond = {}
    tot = [0, 0, 0, 0, 0.0]
    outs = []
    for spk, kind, label, text, pcm in corpus:
        t0 = time.monotonic()
        out = decode_fn(pcm)
        dt = time.monotonic() - t0
        outs.append(out)
        ce = errors(norm(text), norm(out))
        ct = len(norm(text))
        we, wt = wer(text, out)
        bucket = by_cond.setdefault((spk, kind, label), [0, 0, 0, 0, 0.0])
        bucket[0] += ce; bucket[1] += ct; bucket[2] += we; bucket[3] += wt; bucket[4] += dt
        tot[0] += ce; tot[1] += ct; tot[2] += we; tot[3] += wt; tot[4] += dt
    cer = 100.0 * tot[0] / tot[1]
    wer_pct = 100.0 * tot[2] / tot[3]
    cond_str = ' | '.join(
        f'{k[1]}/{k[2]}({k[0].split("-")[2]}):{v[0]}/{v[1]}'
        for k, v in sorted(by_cond.items())
    )
    print(f'SCORES {name}: {cond_str}', flush=True)
    print(f'::notice::MODEL {name}: CER={cer:.2f}% ({tot[0]}/{tot[1]}), WER={wer_pct:.2f}% ({tot[2]}/{tot[3]}), time={tot[4]:.1f}s', flush=True)
    return outs


vosk.SetLogLevel(-1)


def run_vosk_with_conf(model):
    def _dec(samples):
        r = vosk.KaldiRecognizer(model, 16000)
        r.SetWords(True)
        chunks = []
        words = []
        for pos in range(0, len(samples), 1600):
            if r.AcceptWaveform(samples[pos:pos + 1600].tobytes()):
                obj = json.loads(r.Result())
                chunks.append(obj['text'])
                words.extend((w.get('word', ''), w.get('conf', 1.0)) for w in obj.get('result', []))
        obj = json.loads(r.FinalResult())
        chunks.append(obj['text'])
        words.extend((w.get('word', ''), w.get('conf', 1.0)) for w in obj.get('result', []))
        confs = [c for _, c in words]
        avg_conf = (sum(confs) / len(confs)) if confs else 0.0
        return ' '.join(chunks).strip(), min(confs, default=0.0), avg_conf, words
    return _dec


folder = next(Path().glob('vosk-model*'))
base_vosk = vosk.Model(str(folder))
vosk_dec = run_vosk_with_conf(base_vosk)
vosk_details = []
def vosk_only(samples):
    txt, min_c, avg_c, words = vosk_dec(samples)
    vosk_details.append((txt, min_c, avg_c, words))
    return txt
evaluate_model('vosk_v3', vosk_only)
del base_vosk
gc.collect()

for full_root in sorted(Path().glob('full-vosk-model*')):
    sub = next((p for p in full_root.iterdir() if p.is_dir()), full_root)
    try:
        m = vosk.Model(str(sub))
        d = run_vosk_with_conf(m)
        evaluate_model(full_root.name, lambda s, fn=d: fn(s)[0])
        del m
        gc.collect()
    except Exception as e:
        print(f'::notice::Skip {full_root.name}: {e}', flush=True)

shenava_outs = {}
for d in sorted(Path().glob('sherpa-onnx-nemo-ctc-fa-shenava-koochik-*')):
    m = next(d.glob('*.onnx'))
    tag = 'koochik-int8' if 'int8' in m.name else 'koochik-fp32'
    rec = so.OfflineRecognizer.from_nemo_ctc(str(m), str(d / 'tokens.txt'), num_threads=4)
    def _dec(samples, model=rec):
        s = model.create_stream()
        s.accept_waveform(16000, samples.astype(np.float32) / 32768)
        model.decode_stream(s)
        return s.result.text.strip()
    shenava_outs[tag] = evaluate_model(tag, _dec)
    del rec
    gc.collect()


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
            # Shenava heard extra word(s) that Vosk missed (e.g. clipped or noisy)
            out.extend(k_tokens[j1:j2])
        elif tag == 'delete':
            # Vosk has extra word(s); keep only if Vosk was highly confident
            for idx in range(i1, i2):
                if v_confs[idx] >= thresh:
                    out.append(v_tokens[idx])
        else:
            seg_conf = min(v_confs[i1:i2], default=0.0)
            if seg_conf < thresh:
                out.extend(k_tokens[j1:j2])
            else:
                out.extend(v_tokens[i1:i2])
    return ' '.join(out)


for tag, k_outs in shenava_outs.items():
    for thresh in (0.75, 0.85, 0.90):
        ce_tot = ct_tot = we_tot = wt_tot = 0
        for (spk, kind, label, text, _), (v_txt, min_c, avg_c, _), k_txt in zip(corpus, vosk_details, k_outs):
            chosen = k_txt if (min_c < thresh and len(norm(k_txt)) >= len(norm(v_txt)) * 0.7) else v_txt
            ce_tot += errors(norm(text), norm(chosen)); ct_tot += len(norm(text))
            we, wt = wer(text, chosen); we_tot += we; wt_tot += wt
        print(f'::notice::HYBRID-SENT vosk+{tag} (min_conf<{thresh}): CER={100.0*ce_tot/ct_tot:.2f}% ({ce_tot}/{ct_tot}), WER={100.0*we_tot/wt_tot:.2f}% ({we_tot}/{wt_tot})', flush=True)
    for thresh in (0.80, 0.90, 0.95):
        ce_tot = ct_tot = we_tot = wt_tot = 0
        for (spk, kind, label, text, _), (v_txt, min_c, avg_c, v_words), k_txt in zip(corpus, vosk_details, k_outs):
            chosen = word_hybrid(v_words, k_txt, thresh)
            ce_tot += errors(norm(text), norm(chosen)); ct_tot += len(norm(text))
            we, wt = wer(text, chosen); we_tot += we; wt_tot += wt
        print(f'::notice::HYBRID-WORD vosk+{tag} (conf<{thresh}): CER={100.0*ce_tot/ct_tot:.2f}% ({ce_tot}/{ct_tot}), WER={100.0*we_tot/wt_tot:.2f}% ({we_tot}/{wt_tot})', flush=True)
