# راه‌اندازی Firebase برای xArtelegram

این فایل را فقط از Firebase Console متعلق به مالک پروژه دریافت کنید. در Firebase باید Android app با شناسه دقیق `com.xartelegram.app` ساخته شود.

```bash
./setup_firebase.sh /path/to/google-services.json
```

اسکریپت JSON و شناسه بسته را بررسی می‌کند و فایل را با مجوز محدود در `TMessagesProj_App/google-services.json` قرار می‌دهد. فایل در Git نادیده گرفته شده و نباید عمومی شود.

برای GitHub Actions، مقدار Base64 فایل را در Secret با نام `GOOGLE_SERVICES_B64` قرار دهید. Push تا زمانی که تنظیمات معتبر Firebase و تنظیمات سمت Telegram برای اپ فراهم نشده باشند، تأییدشده نیست.

Firebase برای ساخت پایهٔ APK اختیاری است؛ برای Push اختصاصی لازم است.
