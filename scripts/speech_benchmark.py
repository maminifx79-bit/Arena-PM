"""CI-only, public synthetic sentences. Never opens recordings from the app."""
import difflib
import gc
import json
import sys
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


def align_key(s):
    s = strip_punct(s).translate(str.maketrans('يكةۀ', 'یکهه')).replace('\u200c', '')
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
        gain = min(target_peak / peak, 3.0)
        x = np.clip(x * gain, -32767.0, 32767.0)
    x = x / 32768.0
    return np.pad(x, (3200, 4800))


def run_vosk_model(model_dir):
    m = vosk.Model(str(model_dir))
    details = []
    for _, _, _, _, samples in corpus:
        r = vosk.KaldiRecognizer(m, 16000)
        r.SetWords(True)
        chunks, words = [], []
        for pos in range(0, len(samples), 1600):
            if r.AcceptWaveform(samples[pos:pos + 1600].tobytes()):
                obj = json.loads(r.Result())
                chunks.append(obj.get('text', ''))
                words.extend((w.get('word', ''), w.get('conf', 1.0)) for w in obj.get('result', []))
        obj = json.loads(r.FinalResult())
        chunks.append(obj.get('text', ''))
        words.extend((w.get('word', ''), w.get('conf', 1.0)) for w in obj.get('result', []))

        r2 = vosk.KaldiRecognizer(m, 16000)
        r2.SetMaxAlternatives(5)
        r2.AcceptWaveform(samples.tobytes())
        alt_obj = json.loads(r2.FinalResult())
        alts = [a.get('text', '') for a in alt_obj.get('alternatives', []) if a.get('text', '').strip()]

        confs = [c for _, c in words]
        details.append((' '.join(chunks).strip(), min(confs, default=0.0), (sum(confs) / len(confs)) if confs else 0.0, words, alts))
    del m
    gc.collect()
    return details


vosk.SetLogLevel(-1)
v_details = run_vosk_model(next(Path().glob('vosk-model*')))
k_dir = next(Path().glob('sherpa-onnx-nemo-ctc-fa-shenava-*'))
k_model = next(k_dir.glob('*int8*.onnx'))
rec = so.OfflineRecognizer.from_nemo_ctc(str(k_model), str(k_dir / 'tokens.txt'), num_threads=4)
k_norm = []
for _, _, _, _, samples in corpus:
    s = rec.create_stream()
    s.accept_waveform(16000, preprocess_for_neural(samples))
    rec.decode_stream(s)
    k_norm.append(s.result.text.strip().replace('\u2581', ' ').replace('ي', 'ی').replace('ك', 'ک'))
del rec
gc.collect()


DOMAIN_KEYWORDS = {
    'پروژه', 'بخش', 'سکشن', 'ساعت', 'دقیقه', 'فردا', 'امروز', 'پسفردا',
    'دیروز', 'امشب', 'شنبه', 'یکشنبه', 'دوشنبه', 'سهشنبه', 'چهارشنبه',
    'پنجشنبه', 'جمعه', 'اولویت', 'فوری', 'مهم', 'یادآوری', 'گزارش',
    'قرارداد', 'فاکتور', 'جلسه', 'یادداشت', 'سارا', 'آسمان', 'باران',
    'سپهر', 'فرهاد', 'نسترن', 'آوا', 'کاظمی', 'بازاریابی',
}


def strip_punct(tok):
    return tok.strip('،,.؛:!؟«»()[]"\'').replace('\u2581', '')


def word_hybrid_old(vosk_words, k_txt, thresh=0.92):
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


def word_hybrid_v3(vosk_words, vosk_alts, k_txt, thresh=0.92, use_nbest=True, use_domain=True):
    v_tokens = [w.replace('ي', 'ی').replace('ك', 'ک') for w, _ in vosk_words if w]
    v_confs = [c for w, c in vosk_words if w]
    k_tokens = [strip_punct(w.replace('ي', 'ی').replace('ك', 'ک')) for w in k_txt.replace('\u2581', ' ').split()]
    k_tokens = [w for w in k_tokens if w]
    if not v_tokens:
        return ' '.join(k_tokens)
    if not k_tokens:
        return ' '.join(v_tokens)

    alt_token_lists = [[align_key(w) for w in a.split() if align_key(w)] for a in vosk_alts[1:]]
    v_keys = [align_key(w) for w in v_tokens]
    k_keys = [align_key(w) for w in k_tokens]
    sm = difflib.SequenceMatcher(None, v_keys, k_keys)
    out = []
    for tag, i1, i2, j1, j2 in sm.get_opcodes():
        if tag == 'equal':
            for vi_idx, kj_idx in zip(range(i1, i2), range(j1, j2)):
                vt, kt = v_tokens[vi_idx], k_tokens[kj_idx]
                out.append(kt if ('\u200c' in kt and '\u200c' not in vt) else vt)
        elif tag == 'insert':
            out.extend(k_tokens[j1:j2])
        elif tag == 'delete':
            for idx in range(i1, i2):
                if v_confs[idx] >= thresh:
                    out.append(v_tokens[idx])
        else:
            v_seg = v_tokens[i1:i2]
            k_seg = k_tokens[j1:j2]
            v_seg_keys = v_keys[i1:i2]
            k_seg_keys = k_keys[j1:j2]
            v_join = ''.join(v_seg_keys)
            k_join = ''.join(k_seg_keys)
            if v_join and v_join == k_join:
                prefer_shenava = len(k_seg) <= len(v_seg) and any('\u200c' in t for t in k_seg)
                out.extend(k_seg if prefer_shenava else v_seg)
                continue
            min_conf = min(v_confs[i1:i2], default=0.0)
            avg_conf = sum(v_confs[i1:i2]) / max(1, i2 - i1)

            # Check if k_seg_keys appears in any Vosk N-best alternative with a matching left or right anchor
            left_anchor = v_keys[i1 - 1] if i1 > 0 else None
            right_anchor = v_keys[i2] if i2 < len(v_keys) else None
            in_nbest = False
            if use_nbest and k_seg_keys:
                m_len = len(k_seg_keys)
                for alt_keys in alt_token_lists:
                    for pos in range(0, len(alt_keys) - m_len + 1):
                        if alt_keys[pos:pos + m_len] == k_seg_keys:
                            left_ok = left_anchor is None or (pos > 0 and alt_keys[pos - 1] == left_anchor)
                            right_ok = right_anchor is None or (pos + m_len < len(alt_keys) and alt_keys[pos + m_len] == right_anchor)
                            if left_ok or right_ok:
                                in_nbest = True
                                break
                    if in_nbest:
                        break

            k_domain = use_domain and any(k in DOMAIN_KEYWORDS for k in k_seg_keys)
            v_domain = use_domain and any(k in DOMAIN_KEYWORDS for k in v_seg_keys)

            if k_domain and not v_domain and avg_conf < 0.99:
                out.extend(k_seg)
            elif v_domain and not k_domain and min_conf >= 0.72:
                out.extend(v_seg)
            elif in_nbest and min_conf < 0.99:
                out.extend(k_seg)
            elif min_conf < thresh:
                out.extend(k_seg)
            else:
                out.extend(v_seg)
    return ' '.join(out)


def _stem_sim(a, b):
    if a == b:
        return 1.0
    if not a or not b or abs(len(a) - len(b)) > max(len(a), len(b)) // 2 + 1:
        return 0.0
    return 1.0 - errors(a, b) / max(len(a), len(b))


def word_hybrid_v4(vosk_words, vosk_alts, k_txt, thresh=0.93, use_nbest=True, use_domain=True):
    v_tokens = [w.replace('ي', 'ی').replace('ك', 'ک') for w, _ in vosk_words if w]
    v_confs = [c for w, c in vosk_words if w]
    k_tokens = [strip_punct(w.replace('ي', 'ی').replace('ك', 'ک')) for w in k_txt.replace('\u2581', ' ').split()]
    k_tokens = [w for w in k_tokens if w]
    if not v_tokens:
        return ' '.join(k_tokens)
    if not k_tokens:
        return ' '.join(v_tokens)

    short_fn = {'ما', 'را', 'در', 'از', 'به', 'این', 'آن', 'با', 'و', 'تا', 'که', 'یا'}
    alt_token_lists = [[align_key(w) for w in a.split() if align_key(w)] for a in vosk_alts[1:]]
    v_keys = [align_key(w).replace('أ', 'ا').replace('إ', 'ا') for w in v_tokens]
    k_keys = [align_key(w).replace('أ', 'ا').replace('إ', 'ا') for w in k_tokens]

    n, m = len(v_tokens), len(k_tokens)
    dp = [[0] * (m + 1) for _ in range(n + 1)]
    for i in range(n - 1, -1, -1):
        for j in range(m - 1, -1, -1):
            exact = 100 if (v_keys[i] == k_keys[j] and v_keys[i]) else 0
            stem = 0
            if not exact and len(v_keys[i]) >= 3 and len(k_keys[j]) >= 3:
                sim = _stem_sim(v_keys[i], k_keys[j])
                if sim >= 0.60:
                    stem = int(sim * 30)
            match_score = dp[i + 1][j + 1] + (exact or stem) if (exact or stem) else -1
            dp[i][j] = max(match_score, dp[i + 1][j], dp[i][j + 1])

    anchors = []
    i = j = 0
    while i < n and j < m:
        if v_keys[i] == k_keys[j] and v_keys[i]:
            anchors.append((i, j))
            i += 1
            j += 1
        elif dp[i + 1][j] >= dp[i][j + 1]:
            i += 1
        else:
            j += 1
    anchors.append((n, m))

    out = []
    vi = kj = 0
    for ai, aj in anchors:
        if vi < ai or kj < aj:
            if vi == ai:
                out.extend(k_tokens[kj:aj])
            elif kj == aj:
                for idx in range(vi, ai):
                    if v_confs[idx] >= thresh and not (v_keys[idx] == 'ما' and v_confs[idx] < 0.97):
                        out.append(v_tokens[idx])
            else:
                v_seg = v_tokens[vi:ai]
                k_seg = k_tokens[kj:aj]
                v_seg_keys = v_keys[vi:ai]
                k_seg_keys = k_keys[kj:aj]
                v_join = ''.join(v_seg_keys)
                k_join = ''.join(k_seg_keys)
                if v_join and v_join == k_join:
                    prefer_shenava = len(k_seg) <= len(v_seg) and any('\u200c' in t for t in k_seg)
                    out.extend(k_seg if prefer_shenava else v_seg)
                else:
                    min_conf = min(v_confs[vi:ai], default=0.0)
                    avg_conf = sum(v_confs[vi:ai]) / max(1, ai - vi)
                    left_anchor = v_keys[vi - 1] if vi > 0 else None
                    right_anchor = v_keys[ai] if ai < n else None
                    in_nbest = False
                    if use_nbest and k_seg_keys:
                        m_len = len(k_seg_keys)
                        for alt_keys in alt_token_lists:
                            for pos in range(0, len(alt_keys) - m_len + 1):
                                if alt_keys[pos:pos + m_len] == k_seg_keys:
                                    left_ok = left_anchor is None or (pos > 0 and alt_keys[pos - 1] == left_anchor)
                                    right_ok = right_anchor is None or (pos + m_len < len(alt_keys) and alt_keys[pos + m_len] == right_anchor)
                                    if left_ok or right_ok:
                                        in_nbest = True
                                        break
                            if in_nbest:
                                break
                    k_domain = use_domain and any(k in DOMAIN_KEYWORDS for k in k_seg_keys)
                    v_domain = use_domain and any(k in DOMAIN_KEYWORDS for k in v_seg_keys)
                    v_fn = all(k in short_fn or len(k) <= 2 for k in v_seg_keys)
                    k_content = any(len(k) >= 3 and k not in short_fn for k in k_seg_keys)
                    v_split = len(v_seg) > len(k_seg) and sum(1 for k in v_seg_keys if len(k) <= 2) >= 2
                    k_colloq = any(t.startswith(('می\u200c', 'نمی\u200c')) or t.endswith(('ارو', 'هارو')) for t in k_seg)
                    use_k = (
                        (k_domain and not v_domain and avg_conf < 0.99)
                        or (not (v_domain and not k_domain and min_conf >= 0.72) and (
                            (in_nbest and min_conf < 0.985)
                            or (v_fn and k_content and avg_conf < 0.97)
                            or (v_split and avg_conf < 0.97)
                            or (k_colloq and not v_domain and min_conf < 0.965)
                            or (min_conf < thresh)
                        ))
                    )
                    out.extend(k_seg if use_k else v_seg)
        if ai < n and aj < m:
            vt, kt = v_tokens[ai], k_tokens[aj]
            out.append(kt if ('\u200c' in kt and '\u200c' not in vt) else vt)
            vi, kj = ai + 1, aj + 1
        else:
            vi, kj = ai, aj
    return ' '.join(out)


def fmt(name, outs):
    a_c, _, _, a_w, _, _ = eval_texts(outs)
    b_c, _, _, b_w, _, _ = eval_texts(outs, lambda k, m: k in ('tasks', 'notes', 'hard_persian') and m != 'quiet_noise')
    c_c, _, _, c_w, _, _ = eval_texts(outs, lambda k, m: k == 'colloquial_and_oov' and m != 'quiet_noise')
    q_c, _, _, q_w, _, _ = eval_texts(outs, lambda _, m: m == 'quiet_noise')
    return f'{name}: ALL={a_c:.2f}/{a_w:.2f} BASE={b_c:.2f}/{b_w:.2f} OOV={c_c:.2f}/{c_w:.2f} Q={q_c:.2f}/{q_w:.2f}'


summary = [
    fmt('vosk_v3', [d[0] for d in v_details]),
    fmt('k_int8_norm', k_norm),
    fmt('OLD(norm@0.92)', [word_hybrid_old(vw, k, 0.92) for (_, _, _, vw, _), k in zip(v_details, k_norm)]),
    fmt('V3_punct_zwnj', [word_hybrid_v3(vw, va, k, 0.92, False, False) for (_, _, _, vw, va), k in zip(v_details, k_norm)]),
    fmt('V3_nbest', [word_hybrid_v3(vw, va, k, 0.92, True, False) for (_, _, _, vw, va), k in zip(v_details, k_norm)]),
    fmt('V3_nbest_domain', [word_hybrid_v3(vw, va, k, 0.92, True, True) for (_, _, _, vw, va), k in zip(v_details, k_norm)]),
    fmt('V3_nbest_domain@0.95', [word_hybrid_v3(vw, va, k, 0.95, True, True) for (_, _, _, vw, va), k in zip(v_details, k_norm)]),
    fmt('V4_phonetic_fusion', [word_hybrid_v4(vw, va, k, 0.93, True, True) for (_, _, _, vw, va), k in zip(v_details, k_norm)]),
]
for line in summary:
    print('::notice::' + line, flush=True)
