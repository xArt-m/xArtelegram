# وضعیت تأییدشدهٔ پروژه — ۲۶ دسامبر ۲۰۲۶ (سند شواهد، بدون ادعا)

این سند فقط چیزهایی را ثبت می‌کند که با **دستور مستقیم و خروجی واقعی** تأیید شده‌اند. هر جملهٔ بدون شاهد در این فایل وجود ندارد. هدف: رفع تناقض Commitها و روشن‌کردن «چه کدی واقعاً وجود دارد» و «چه چیزی در این محیط قابل انجام است».

---

## ۱. Repository / Branch / HEAD (واقعی)

```
$ git rev-parse --abbrev-ref HEAD   → arena/ddc3795e-xartelegram
$ git rev-parse HEAD                → 8a5327db2ba3f1cefe0090fb2f340736395d27ab
$ git log --all --oneline
8a5327d (HEAD) Add handoff brief for the Shad client rebuild …
c9706c9 (origin/main, main) Initial xArtelegram Android source
```

- مخزن محلی در ابتدا **shallow/grafted** بود؛ `git fetch --unshallow` انجام شد و همهٔ شاخه‌های ریموت دریافت شدند.
- شاخهٔ این نشست (`ddc3795e`) از `c9706c9` منشعب شده و **فقط یک کامیت مستندات** دارد. هیچ کد شادی روی این شاخه نیست.

---

## ۲. حل تناقض Commitها

| Commit | وجود | روی کدام شاخه | محتوا (بر اساس `git show`) |
|---|---|---|---|
| `8a5327d` | ✅ موجود | `arena/ddc3795e-xartelegram` (همین شاخه) | فقط `HANDOFF/BRIEF_FOR_NEW_DEVELOPER_FA.md`. هیچ کدی. |
| `c407d1a` | ✅ موجود، **نه روی این شاخه** | `origin/arena/6b861b20-xartelegram` | Phase 4a: `WireCrypto`+transformV6/tmp-session، `KeystoreSessionStore` (AES-GCM، fail-closed)، `AuthRepository`، `ShadAccountService`، `ShadLoginFragment`. پیام کامیت خودش می‌گوید «NOT live-verified». |
| `a0f332d` | ✅ موجود، **نه روی این شاخه** | `origin/arena/6b861b20-xartelegram` | Phase 4b: init سرویس در `ApplicationLoader`، `ShadLoginFragment` جای صفحهٔ ورود تلگرام، گارد MTProto روی حساب شل. |
| `2ccee25` | ✅ موجود | `origin/arena/6b861b20-xartelegram` (HEAD آن شاخه) | Phase 4c: بستن مسیرهای نمایش ورود تلگرام در ۱۳ فایل UI. |
| `3248b00` | ✅ موجود | جدّ `6b861b20`، تگ `backup/pre-rebuild-v2.1.3` روی `f72a94a` | نسخهٔ `xA Sh 2.1.3 (205)`: همان بیلدی که CI آن را با موفقیت ساخته (بخش ۴). |

**نتیجه:** `c407d1a` و `a0f332d` واقعی‌اند، اما روی شاخهٔ این نشست نیستند. ادعاهایشان در حد **کدِ موجود + بیلد موفق CI** تأیید می‌شود؛ ادعای «ورود شاد کار کرد» در هیچ‌کدام نیست و خودِ کامیت‌ها صریحاً می‌گویند تأیید زنده نشده.

شاخه‌های موجود روی ریموت:

```
origin/arena/6b861b20-xartelegram  2ccee25  ← پیشرفته‌ترین خط (Phase 4c)
origin/arena/5a7215ac-xartelegram  4e5a4fd  ← خط موازی (first-run gate + bridge)
origin/arena/680c802e-xartelegram  2f844c1  ← Draft Release v1.05
origin/arena/f65d7e71-xartelegram  888063a  ← نسخهٔ قدیمی‌تر (Hyper Island و…)
origin/arena/ddc3795e-xartelegram  8a5327d  ← این نشست (فقط مستندات)
tag    backup/pre-rebuild-v2.1.3   f72a94a
```

---

## ۳. «کدام کد واقعاً وجود دارد؟» (بازرسی مستقیم شاخهٔ ۶b861b20)

| بررسی | دستور | نتیجه |
|---|---|---|
| حجم تغییر نسبت به مبنا | `git diff --stat c9706c9 origin/arena/6b861b20-xartelegram` | **۱۴۲ فایل، ۱۰٫۶۹۹ خط افزوده، ۱۲۷ خط حذف‌شده** |
| فایل‌های مرتبط با شاد | `git ls-tree -r --name-only … \| grep -ci shad` | **۱۵۳** |
| بستهٔ مستقل سرویس | مسیر | `org/telegram/messenger/shadservice/{auth,config,crypto,diag,errors,model,service,session,sync,transport,ui}` |
| وابستگی شاد به tgnet | `git grep -n "import org.telegram.tgnet" … -- 'messenger/shad*'` | **۰ مورد** (لایهٔ شاد به MTProto وابسته نیست) |
| کلید قطع MTProto | `tgnet/ConnectionsManager.java` خط ۴۳۲–۴۵۸ | گارد واقعی: اگر حساب شاد وجود داشته باشد، درخواست MTProto حساب شل با `TL_error 400 SHAD_SHELL_NO_MTPROTO` بسته می‌شود |
| مسیرهای ورود تلگرام | `git grep -ln ShadLoginFragment` | **۱۳ فایل UI** به صفحهٔ ورود شاد هدایت شده‌اند (Intro، Launch، MainTabs ×۲، Logout، Profile، ExternalAction، Dialogs، Privacy، ActionIntro، Billing، UserInfo، XArtAccounts) |
| دادهٔ ساختگی | `git grep -niE "\b(mock\|fake\|stub\|dummy\|hardcod\|placeholder)\b"` در کد شاد | فقط ۳ مورد و همه **کامنت‌هایی که ساختن دادهٔ جعلی را ممنوع می‌کنند**؛ هیچ تابع ساختگی‌ای وجود ندارد |

---

## ۴. شواهد بیلد (GitHub Actions = کامپایلر مرجع)

`gh run list` روی همین مخزن (۲۰ اجرای آخر):

| نتیجه | تعداد | نمونه |
|---|---|---|
| success | ۸ (روی `6b861b20`) + ۳ (روی `5a7215ac`) | run `51940828922` @ `3248b00` |
| failure | ۵ | run `51921546322` @ `a2c6e82` |
| cancelled | ۴ | — |
| in_progress | ۱ | run `51953161690` @ `2ccee25` (شروع ۱۳:۱۷ UTC امروز) |

آرتیفکت تأییدشده:

```
run 51940828922  branch=arena/6b861b20-xartelegram  sha=3248b00  conclusion=success
artifact: xart-sh-apk   size=145,792,325 bytes   expired=false
url: https://github.com/xArt-m/xArtelegram/actions/runs/51940828922
```

یعنی **یک APK واقعی و قابل دانلود وجود دارد** (نسخهٔ ۲٫۱٫۳ / کد `3248b00`). انتشار Draft هم ثبت شده: `xArt Sh 1.05 debug build (2f844c1)`.

> نکتهٔ صداقتی که خودِ شاخه هم در `KNOWN_ISSUES.md` نوشته: «Live Shad wire format not yet proven on a real account» و «No compile run locally; GitHub Actions is the compiler of record». بیلد موفق ≠ ورود موفق.

---

## ۵. موانع قطعی این محیط (با خطای واقعی)

```
$ java -version
bash: java: command not found
$ which gradle javac sdkmanager
(خروجی خالی)
$ echo $ANDROID_HOME
unset
$ df -h /home/user
/dev/root 21G  1.4G used  19G avail
```

```
$ curl -o /dev/null -w '%{http_code}' --max-time 10 <host>
https://dl.google.com/android/repository/repository2-3.xml   000
https://services.gradle.org/distributions/                   000
https://maven.google.com/                                    000
https://repo1.maven.org/maven2/                              000
https://shgetdcmess.iranlms.ir                               000
https://web.shad.ir                                          000
https://shadmessenger125.iranlms.ir                          000
https://api.github.com                                       200   (فقط گیت‌هاب باز است)
```

نتیجهٔ الزامی:

1. **کامپایل محلی در این سندباکس غیرممکن است** (نه JDK، نه Android SDK/NDK، نه دسترسی به dl.google.com / Maven / Gradle، و ۱۹GB فضای آزاد در برابر نیاز ~۴۰GB بیلد native تلگرام). تنها کامپایلر معتبر = GitHub Actions.
2. **آزمایش زندهٔ شاد از این محیط غیرممکن است**: هر سه میزبان شاد کد ۰۰۰ می‌دهند. این با یادداشت شاخهٔ قبلی هم هم‌خوان است: «Shad DCs only answer Iranian IPs». پس **ورود واقعی، فقط با دستگاه/شبکهٔ ایران و حساب واقعی قابل تأیید است** — و آن تست فقط با تو امکان‌پذیر است.

---

## ۶. چه چیزی هنوز اثبات نشده (و ادعا نمی‌شود)

بر اساس `KNOWN_ISSUES.md` آن شاخه + بازرسی من:

| # | مورد | وضعیت واقعی |
|---|---|---|
| U1 | ورود واقعی شاد روی حساب واقعی | **اثبات‌نشده** (نیازمند تست دستگاه در ایران) |
| U2 | صحت نهایی ناقل v6 (انتخاب هاست، فیلدهای `registerDevice`، هدرهای آپلود، رفتار two-step) | **اثبات‌نشده** — نقاط محتمل ناسازگاری |
| U3 | **اصلاح‌شده در ۲۶ دسامبر:** این جمله که «لیست گفتگو از مسیر تلگرام رندر می‌شود» از سند `KNOWN_ISSUES` **قبل از ۲.۱.۳** می‌آمد و کهنه است. کد `2.1.3`+merge، `DialogsActivity` را با `ShadUnifiedAdapter` به دادهٔ شاد وصل می‌کند؛ کمبود واقعی فقط «فیلتر بر اساس حساب» و «بَج اختصاصی سلول» است. جزئیات: `HANDOFF/U3_STATUS.md` |
| U4 | اعلان‌ها | روی polling (`getUpdates`)؛ WebSocket/push واقعی شاد اثبات نشده |
| U5 | باقی‌مانده‌های تلگرام (Stories/Calls/Contacts/Premium/Stars) | از ناوبری اصلی حذف شده‌اند اما از سورس حذف نشده‌اند |
| U6 | بیلد `2ccee25` (Phase 4c) | در حال اجرا در CI؛ نتیجه هنوز نامشخص |

---

## ۷. تصمیم لازم برای ادامه (تنها گلوگاه غیرفنی)

دو مسیر موجود است و انتخابش با توست، چون هر دو «قبلاً گفته‌شده» را نقض می‌کنند:

- **مسیر A — ادامه روی خط موجود:** شاخهٔ `arena/6b861b20-xartelegram` (۱۵۳ فایل کد شاد، ۸ بیلد موفق، APK موجود) به شاخهٔ این نشست ادغام شود و فاز بعدی (U3: اتصال واقعی Inbox به UI + سپس U1/U2 با تست دستگاه) روی آن انجام شود.
- **مسیر B — بازسازی تمیز روی همین شاخه:** طبق دستور اولیه («پروژهٔ جدید از پایه»)، معماری از صفر روی `ddc3795e` ساخته شود؛ یعنی ۱۵۳ فایل موجود کنار گذاشته شود.
- **مسیر C — ادامه در نشست خودش:** کار روی همان شاخهٔ `6b861b20` ادامه یابد و این شاخه فقط مستندات بماند.

در هر سه مسیر، **گام بعدی که فقط با تو ممکن است**: نصب APK آرتیفکت `xart-sh-apk` (بیلد `3248b00`) روی دستگاه با شبکهٔ ایران، و فرستادن این سه چیز:
1. اسکرین‌شات/متن خطای ورود (اگر خطا داد) یا نتیجهٔ ورود موفق،
2. خروجی `files/shad_diagnostics.log` از دستگاه،
3. اینکه کدام مرحله شکست می‌خورد: `sendCode` / `signIn` / `registerDevice` / دریافت چت‌ها.

بدون این سه قلم، هر «اصلاح» بعدی حدس است — و حدس زدن ممنوع است.
