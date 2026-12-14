# راه‌اندازی سرویس شخصی

در میزبان Docker از ریشهٔ مخزن:

```sh
docker build -t project-manager-api backend
umask 077
cp -n backend/config.example.env "$HOME/projectmanager.env"
chmod 600 "$HOME/projectmanager.env"
```

فایل محیط را خارج از مخزن در ویرایشگر امن طبق [راهنمای کلید](API_SETUP.md) تنظیم کنید. برای نگهداری مصرف یک volume پایدار لازم است:

```sh
docker run -d --name projectmanager --restart unless-stopped --env-file "$HOME/projectmanager.env" \
  -v projectmanager-meter:/home/api/data -p 127.0.0.1:8000:8000 project-manager-api
curl -f http://127.0.0.1:8000/v1/health
```

پورت محلی را مستقیماً عمومی نکنید. یک reverse proxy با گواهی معتبر HTTPS، مهلت کافی برای درخواست صوتی، محدودیت حجم و بدون ثبت بدنه یا Authorization لازم است. فقط یک worker اجرا کنید. سلامت فقط بالا بودن فرایند را گزارش می‌کند، نه اعتبار کلید یا مدل. تست پس از راه‌اندازی: مسیر `/v1/usage` بدون احراز هویت باید ۴۰۱ بدهد. با توکن اپ و TLS باید بودجه نمایش داده شود.

`POST /v1/speech/transcribe`: فایل WAV، `request_id` از نوع UUID، `segment_index` از صفر، `segment_count` یک تا سه، `language=fa` و هدر `Idempotency-Key` برابر `uuid:index`. `POST /v1/tasks/extract`: متن، زمان ضبط با offset، منطقه و فهرست پروژه‌ها به‌شکل JSON. `POST /v1/voice/process`: فیلدهای multipart به نام `audio` به ترتیب، `request_id` و `context` (رشتهٔ JSON حاوی همان ورودی استخراج بدون transcript). سقف کل بدنه برای مسیر ترکیبی حدود ۲۵ مگابایت است؛ برای ضبط طولانی قطعات را مستقل ارسال کنید.
