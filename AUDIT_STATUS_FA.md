# گزارش ممیزی xArtelegram

تاریخ آخرین بررسی: ۱۶ دسامبر ۲۰۲۶

## تنظیمات نهایی انتخاب‌شده برای سازگاری عمومی
- `applicationId`: `com.xartelegram.app`
- `minSdk`: 23 (Android 6.0+)
- `compileSdk`: 36
- `targetSdk`: 36
- `NDK`: `27.2.12479018`
- `CMake`: `3.22.1`
- ABIها: `armeabi-v7a`, `arm64-v8a`, `x86`, `x86_64`
- API تلگرام از متغیرهای محیطی یا `local.properties` خوانده می‌شود؛ هیچ کلید محرمانه‌ای در سورس/ZIP ذخیره نشده است.

## اصلاحات انجام‌شده در این بسته
- تنظیمات اشتباه Android 17/API 37 حذف و به `minSdk 23`, `compileSdk 36`, `targetSdk 36` اصلاح شد.
- چهار ABI در ماژول اصلی و اپ فعال شد.
- `build.sh` فقط Android SDK 36، NDK و CMake موردنیاز را نصب می‌کند.
- GitHub Actions نیز با SDK 36 و JDK 21 هماهنگ شد.
- `verify_source.sh` اکنون تنظیمات جدید SDK و ABIها را کنترل می‌کند.
- API ID/Hash از environment یا `local.properties` خوانده می‌شود و در فایل‌های قابل انتشار قرار نمی‌گیرد.

## تست‌های انجام‌شده
- سلامت ZIP ورودی: موفق.
- بررسی ساختار Gradle و تنظیمات SDK/ABI: موفق.
- بررسی syntax اسکریپت‌های Shell با `bash -n`: موفق.
- بررسی اولیهٔ `verify_source.sh`: تنظیمات پروژه PASS؛ وابستگی‌ها FAIL چون دریافت نشده‌اند.
- تلاش واقعی برای دریافت اولین وابستگی از GitHub: ناموفق به‌علت DNS (`Could not resolve host: github.com`).
- Android SDK/NDK در محیط فعلی نصب نیست.
- Gradle build، تولید APK، نصب روی دستگاه، ورود، ارسال پیام و Push در این محیط اجرا نشده‌اند.

## مواردی که هنوز برای APK واقعی لازم‌اند
1. دریافت همهٔ ۲۸ وابستگی در `deps.lock` با اینترنت فعال؛ سپس `./verify_source.sh` باید بدون dependency errors تمام شود.
2. Android SDK 36، NDK `27.2.12479018` و CMake `3.22.1`.
3. API ID و API Hash معتبر و تازهٔ مالک در environment یا `local.properties`. کلیدی که قبلاً در گفتگو افشا شده نباید دوباره استفاده شود.
4. Firebase اختصاصی برای `com.xartelegram.app` و `TMessagesProj_App/google-services.json` برای Push؛ بدون آن Push واقعی تنظیم نشده است.
5. برای Release، keystore و رمزهای امضای اختصاصی مالک. Debug build از کلید debug محلی استفاده می‌کند.

## ساخت
```bash
cp local.properties.example local.properties
# مقدارهای SDK path و Telegram API credentials را در local.properties تکمیل کنید
./build.sh
```

خروجی مورد انتظار: `TMessagesProj_App/build/outputs/apk/`

**وضعیت بسته:** تنظیمات و اسکریپت‌های ساخت آماده‌سازی شده‌اند؛ این بسته هنوز Build-verified نیست و نباید تا موفقیت Build و تست دستگاه به‌عنوان APK آماده یا اتصال واقعی تأییدشده معرفی شود.
