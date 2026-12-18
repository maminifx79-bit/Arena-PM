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
    ],
    'colloquial_and_oov': [
        'می خوام برم خونه و بعدش گزارش پروژه سپهر رو برای فرهاد بفرستم',
        'اگه میشه فایلارو تا فردا آماده کن و برای نسترن ارسال کن',
        'توی پروژه آوا با مهندس کاظمی درباره سرور و دیتابیس صحبت کردیم',
        'یه کار دیگه هم دارم خرید قهوه و بستنی برای جلسه عصر',
        'قرارداد پرسنل و پیش فاکتور ماه گذشته را بررسی و تایید کنم',
        'بروزرسانی اپلیکیشن و بهینه سازی مصرف باتری در اولویت اول است',
    ],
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


def loose_key(s):
    s = s.translate(str.maketrans('يكةأإآۀ', 'یکهاااه'))
    return ''.join(c for c in s if c.isalnum())


def wer(ref_s, hyp_s):
    def tok(s):
        s = s.translate(str.maketrans('يكةأإآ\u200c', 'یکهااا '))
        cleaned = ''.join(c if (c.isalnum() or c.isspace()) else ' ' for c in s)
        return [w for w in cleaned.split() if w]
    a, b = tok(ref_s), tok(hyp_s)
    return errors(a, b), len(a)


def synthesize(text, voice, mode, rng):
    config = so.GenerationConfig()
    config.speed = 1.12 if mode in ('noise', 'quiet_noise') else 1.0
    config.phoneme_codepoints = [[ord(c) for c in sent] for sent in phonemize_espeak(text, "fa")]
    audio = voice.generate("", config)
    x = np.array(audio.samples)
    assert len(x) > 5000
    x = np.interp(np.arange(0, len(x), audio.sample_rate / 16000), np.arange(len(x)), x)
    if mode == 'noise':
        x += rng.normal(0, np.std(x) * 0.1, len(x))
    elif mode == 'quiet_noise':
        x = x * 0.10 + rng.normal(0, np.std(x) * 0.015, len(x))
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
                        synthesize(text, voice, 'noise' if noisy else 'clean', rng).tofile(dest / file)
                        print(file, kind, 'noise' if noisy else 'clean', text, sep='\t', file=index)
    sys.exit(0)

all_sets = {**sentences, **hard_sentences}
corpus = []
rng = np.random.default_rng(45)
for speaker, voice in voices():
    for kind, texts in all_sets.items():
        modes = ('clean', 'noise', 'quiet_noise') if kind in ('tasks', 'colloquial_and_oov') else ('clean', 'noise')
        for mode in modes:
            for text in texts:
                pcm = np.pad(synthesize(text, voice, mode, rng), (3200, 9600))
                corpus.append((speaker.name, kind, mode, text, pcm))
    del voice
gc.collect()


def eval_texts(outs, subset_filter=None):
    ce = ct = we = wt = 0
    for (_, kind, mode, text, _), out in zip(corpus, outs):
        if subset_filter and not subset_filter(kind, mode):
            continue
        ce += errors(norm(text), norm(out)); ct += len(norm(text))
        w1, w2 = wer(text, out); we += w1; wt += w2
    return 100.0 * ce / ct, ce, ct, 100.0 * we / wt, we, wt


def preprocess_for_neural(samples: np.ndarray) -> np.ndarray:
    x = samples.astype(np.float32)
    if x.size == 0:
        return x
    x = x - np.mean(x)
    peak = float(np.max(np.abs(x)))
    if peak > 160.0:
        target_peak = 0.72 * 32768.0
        gain = min(target_peak / peak, 8.0)
        x = np.clip(x * gain, -32767.0, 32767.0)
    x = x / 32768.0
    return np.pad(x, (1600, 3200))


def run_vosk_model(model_dir):
    m = vosk.Model(str(model_dir))
    details = []
    t0 = time.monotonic()
    for _, _, _, _, samples in corpus:
        r = vosk.KaldiRecognizer(m, 16000)
        r.SetWords(True)
        r.SetMaxAlternatives(5)
        chunks, words, alts = [], [], []
        for pos in range(0, len(samples), 1600):
            if r.AcceptWaveform(samples[pos:pos + 1600].tobytes()):
                obj = json.loads(r.Result())
                alt_list = obj.get('alternatives', [])
                if alt_list:
                    top = alt_list[0]
                    chunks.append(top.get('text', ''))
                    words.extend((w.get('word', ''), w.get('conf', 1.0)) for w in top.get('result', []))
                    alts.append([a.get('text', '') for a in alt_list if a.get('text', '').strip()])
                else:
                    chunks.append(obj.get('text', ''))
                    words.extend((w.get('word', ''), w.get('conf', 1.0)) for w in obj.get('result', []))
        obj = json.loads(r.FinalResult())
        alt_list = obj.get('alternatives', [])
        if alt_list:
            top = alt_list[0]
            chunks.append(top.get('text', ''))
            words.extend((w.get('word', ''), w.get('conf', 1.0)) for w in top.get('result', []))
            alts.append([a.get('text', '') for a in alt_list if a.get('text', '').strip()])
        else:
            chunks.append(obj.get('text', ''))
            words.extend((w.get('word', ''), w.get('conf', 1.0)) for w in obj.get('result', []))
        confs = [c for _, c in words]
        flat_alts = [' '.join(a) for a in zip(*alts)] if len(alts) == 1 else [t for grp in alts for t in grp]
        details.append((' '.join(chunks).strip(), min(confs, default=0.0), (sum(confs) / len(confs)) if confs else 0.0, words, flat_alts))
    dt = time.monotonic() - t0
    del m
    gc.collect()
    return details, dt


vosk.SetLogLevel(-1)
vosk_runs = {}
for label, root in [
    ('vosk_v3', next(Path().glob('vosk-model*'))),
]:
    details, dt = run_vosk_model(root)
    outs = [d[0] for d in details]
    cer, ce, ct, wer_p, we, wt = eval_texts(outs)
    q_cer, _, _, q_wer, _, _ = eval_texts(outs, lambda _, m: m == 'quiet_noise')
    b_cer, _, _, b_wer, _, _ = eval_texts(outs, lambda k, m: k in ('tasks', 'notes', 'hard_persian') and m != 'quiet_noise')
    vosk_runs[label] = details
    print(f'::notice::MODEL {label}: ALL={cer:.2f}%/{wer_p:.2f}% | BASE={b_cer:.2f}%/{b_wer:.2f}% | QUIET={q_cer:.2f}%/{q_wer:.2f}% | time={dt:.1f}s', flush=True)


def run_sherpa(tag, rec, normalize_audio=False):
    t0 = time.monotonic()
    outs = []
    for _, _, _, _, samples in corpus:
        s = rec.create_stream()
        wav = preprocess_for_neural(samples) if normalize_audio else (samples.astype(np.float32) / 32768.0)
        s.accept_waveform(16000, wav)
        rec.decode_stream(s)
        outs.append(s.result.text.strip().replace('\u2581', ' ').replace('ي', 'ی').replace('ك', 'ک'))
    dt = time.monotonic() - t0
    cer, ce, ct, wer_p, we, wt = eval_texts(outs)
    q_cer, _, _, q_wer, _, _ = eval_texts(outs, lambda _, m: m == 'quiet_noise')
    b_cer, _, _, b_wer, _, _ = eval_texts(outs, lambda k, m: k in ('tasks', 'notes', 'hard_persian') and m != 'quiet_noise')
    print(f'::notice::MODEL {tag}: ALL={cer:.2f}%/{wer_p:.2f}% | BASE={b_cer:.2f}%/{b_wer:.2f}% | QUIET={q_cer:.2f}%/{q_wer:.2f}% | time={dt:.1f}s', flush=True)
    return outs


neural_runs = {}
for d in sorted(Path().glob('sherpa-onnx-nemo-ctc-fa-shenava-*')):
    m = next(d.glob('*.onnx'))
    family = 'pizeh' if 'pizeh' in d.name else ('rizeh' if 'rizeh' in d.name else 'koochik')
    tag = f"{family}_{'int8' if 'int8' in m.name else 'fp32'}"
    rec = so.OfflineRecognizer.from_nemo_ctc(str(m), str(d / 'tokens.txt'), num_threads=4)
    neural_runs[tag] = run_sherpa(tag, rec, normalize_audio=False)
    if tag == 'koochik_int8':
        neural_runs[f'{tag}_norm'] = run_sherpa(f'{tag}_norm', rec, normalize_audio=True)
    del rec
    gc.collect()

for d in sorted(Path().glob('sherpa-onnx-dolphin-*')):
    m = next(d.glob('*.onnx'))
    rec = so.OfflineRecognizer.from_dolphin_ctc(str(m), str(d / 'tokens.txt'), num_threads=4)
    neural_runs['dolphin_small_int8'] = run_sherpa('dolphin_small_int8', rec, normalize_audio=True)
    del rec
    gc.collect()

for d in sorted(Path().glob('sherpa-onnx-whisper-*')):
    enc = next(d.glob('*encoder*.onnx'))
    dec = next(d.glob('*decoder*.onnx'))
    tok = next(d.glob('*tokens.txt'))
    rec = so.OfflineRecognizer.from_whisper(str(enc), str(dec), str(tok), language='fa', task='transcribe', num_threads=4)
    neural_runs['whisper_base'] = run_sherpa('whisper_base', rec, normalize_audio=True)
    del rec
    gc.collect()


def word_hybrid_old(vosk_words, k_txt, thresh):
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


def word_hybrid_smart(vosk_words, vosk_alts, k_txt, thresh=0.90):
    v_tokens = [w.replace('ي', 'ی').replace('ك', 'ک') for w, _ in vosk_words if w]
    v_confs = [c for w, c in vosk_words if w]
    k_tokens = [w.replace('ي', 'ی').replace('ك', 'ک') for w in k_txt.replace('\u2581', ' ').split() if w]
    if not v_tokens:
        return ' '.join(k_tokens)
    if not k_tokens:
        return ' '.join(v_tokens)

    alt_words = set()
    for alt in vosk_alts:
        for w in alt.split():
            alt_words.add(loose_key(w))

    v_keys = [loose_key(w) for w in v_tokens]
    k_keys = [loose_key(w) for w in k_tokens]
    sm = difflib.SequenceMatcher(None, v_keys, k_keys)
    out = []
    for tag, i1, i2, j1, j2 in sm.get_opcodes():
        if tag == 'equal':
            for vi, kj in zip(range(i1, i2), range(j1, j2)):
                vt, kt = v_tokens[vi], k_tokens[kj]
                out.append(kt if '\u200c' in kt and '\u200c' not in vt else vt)
        elif tag == 'insert':
            out.extend(k_tokens[j1:j2])
        elif tag == 'delete':
            # Keep Vosk token only if high confidence and not a stutter/artifact
            for idx in range(i1, i2):
                if v_confs[idx] >= 0.90:
                    out.append(v_tokens[idx])
        else:
            v_seg = v_tokens[i1:i2]
            k_seg = k_tokens[j1:j2]
            v_join = loose_key(''.join(v_seg))
            k_join = loose_key(''.join(k_seg))
            # Compound / ZWNJ equivalence (e.g. "می خوام" == "می‌خوام")
            if v_join == k_join:
                out.extend(k_seg if len(k_seg) <= len(v_seg) else v_seg)
                continue
            min_conf = min(v_confs[i1:i2], default=0.0)
            avg_conf = sum(v_confs[i1:i2]) / max(1, i2 - i1)
            sim = difflib.SequenceMatcher(None, v_join, k_join).ratio()
            # If Vosk's other N-best alternatives contain Shenava's exact words, trust Shenava
            k_in_alts = all(loose_key(w) in alt_words for w in k_seg)
            if k_in_alts and min_conf < 0.95:
                out.extend(k_seg)
            elif sim >= 0.72 and len(v_join) > len(k_join) and avg_conf >= 0.72:
                # Shenava dropped a letter in a close word while Vosk spelled the full word confidently
                out.extend(v_seg)
            elif sim >= 0.72 and len(k_join) > len(v_join) and min_conf < 0.95:
                # Vosk dropped a letter or ending while Shenava kept the full word
                out.extend(k_seg)
            elif min_conf < thresh:
                out.extend(k_seg)
            else:
                out.extend(v_seg)
    return ' '.join(out)


hybrids = []
for v_name, v_details in vosk_runs.items():
    for s_name, k_outs in neural_runs.items():
        if 'koochik' not in s_name:
            continue
        outs_old = [word_hybrid_old(vw, k, 0.92) for (_, _, _, vw, _), k in zip(v_details, k_outs)]
        cer, _, _, wer_p, _, _ = eval_texts(outs_old)
        b_cer, _, _, b_wer, _, _ = eval_texts(outs_old, lambda k, m: k in ('tasks', 'notes', 'hard_persian') and m != 'quiet_noise')
        q_cer, _, _, q_wer, _, _ = eval_texts(outs_old, lambda _, m: m == 'quiet_noise')
        hybrids.append(f'OLD({v_name}+{s_name}) ALL={cer:.2f}%/{wer_p:.2f}% BASE={b_cer:.2f}%/{b_wer:.2f}% Q={q_cer:.2f}%/{q_wer:.2f}%')

        for th in (0.88, 0.92, 0.95):
            outs_new = [word_hybrid_smart(vw, va, k, th) for (_, _, _, vw, va), k in zip(v_details, k_outs)]
            cer, _, _, wer_p, _, _ = eval_texts(outs_new)
            b_cer, _, _, b_wer, _, _ = eval_texts(outs_new, lambda k, m: k in ('tasks', 'notes', 'hard_persian') and m != 'quiet_noise')
            q_cer, _, _, q_wer, _, _ = eval_texts(outs_new, lambda _, m: m == 'quiet_noise')
            hybrids.append(f'SMART({v_name}+{s_name}@{th}) ALL={cer:.2f}%/{wer_p:.2f}% BASE={b_cer:.2f}%/{b_wer:.2f}% Q={q_cer:.2f}%/{q_wer:.2f}%')

for h in hybrids:
    print(f'::notice::{h}', flush=True)
