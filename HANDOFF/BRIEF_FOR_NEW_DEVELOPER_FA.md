# بریف تحویل پروژه — «X.Art Shad»: کلاینت شاد روی پایهٔ رابط کاربری تلگرام اندروید

**نسخهٔ سند:** ۱٫۰
**تاریخ:** ۲۶ دسامبر ۲۰۲۶
**مخزن مبنا:** `xArt-m/xArtelegram` — کامیت `c9706c9cd553133939172c1a487f97b707cf0f80` (شاخهٔ `main`)
**تقدیم‌شده به:** توسعه‌دهنده یا هوش مصنوعی جدیدی که باید معماری را از پایه بازسازی کند
**مخاطب انسانی/عامل دریافت‌کننده:** این سند را کامل بخوان. پیش از هر تغییری در کد، بخش ۹ (روال کار) الزام‌آور است.

---

## راهنمای استفاده از این سند

این سند سه لایه دارد و هر سه باید خوانده شود:

1. **بخش‌های ۱ تا ۴** — خواستهٔ مالک پروژه، سه شرط اجباری، محدودیت فنی و خط قرمزها. اینها قابل مذاکره نیستند.
2. **بخش‌های ۵ تا ۸** — وضعیت واقعی و تأییدشدهٔ مخزن امروز، خطاهای بیلد قبلی، ورودی‌هایی که باید از مالک گرفته شود، و نقطهٔ شروع پژوهش پروتکل شاد.
3. **بخش‌های ۹ تا ۱۱ و ضمیمهٔ A** — روال کار، قالب گزارش، معیار پذیرش و **متن کامل و بدون تغییر مشخصات مهندسی** (ضمیمهٔ A) که سند اصلی و الزام‌آور پروژه است.

اگر بین بخش‌های فارسی این سند و ضمیمهٔ A تناقضی دیده شد، **ضمیمهٔ A مقدم است**؛ بخش‌های فارسی فقط زمینه، فکت‌های مخزن و شرایط همکاری را اضافه می‌کنند.

---

## ۰) پیام آماده برای شروع گفتگو (این را همراه فایل برای توسعه‌دهندهٔ جدید بفرست)

> پروژهٔ جدید: ساخت یک کلاینت کامل و واقعی شاد (X.Art Shad) روی پایهٔ سورس عمومی کلاینت اندروید تلگرام که در همین مخزن هست.
> فایل `HANDOFF/BRIEF_FOR_NEW_DEVELOPER_FA.md` را کامل بخوان؛ ضمیمهٔ A آن مشخصات مهندسی الزام‌آور است.
> ترتیب کار اجباری است: **اول گزارش معماری و نقشهٔ وابستگی‌ها**، بعد کدنویسی. تا گزارش فاز ۱ تأیید نشده، هیچ فایلی تغییر نده.
> هیچ اتصال، اعتبارنامه، پروکسی یا fallback تلگرام مجاز نیست. هیچ داده، پیام، مخاطب، فایل، ری‌اکشن، کاربر یا نشانگر اتصال ساختگی مجاز نیست.
> کار در شاخه/پوشهٔ جداگانه و بدون دست‌زدن به نسخهٔ فعلی. نسخهٔ قبلی باید سالم و قابل بازگشت بماند.
> در پایان هر فاز: بیلد، خروجی گزارش، و شواهد واقعی از درخواست‌های شبکه به سرورهای شاد. ادعای «انجام شد» بدون شواهد شبکه پذیرفته نیست.

---

## ۱) خلاصه در یک پاراگراف

مالک پروژه یک **کلاینت غیررسمی شاد** می‌خواهد که تجربهٔ کاربری کلاینت اندروید تلگرام را نگه دارد، اما **تمام لایهٔ ارتباطی، احراز هویت، حساب‌ها، پیام‌ها، مخاطبین، گروه‌ها، کانال‌ها، رسانه، ری‌اکشن‌ها، جست‌وجو و اعلان‌ها با سرویس‌های واقعی شاد کار کنند**. تلاش قبلی کنار گذاشته شده است. از آن تلاش فقط دو چیز به ارث می‌رسد: **فهرست خطاهای بیلد** و **فهرست مشکلات رفتاری گزارش‌شده** (بخش ۶). مبنای کد، همان سورس تلگرام اندروید در این مخزن است که به‌عنوان «پوستهٔ آمادهٔ رابط کاربری» استفاده می‌شود — نه به‌عنوان بک‌اند. کار باید از پایه معماری‌شده و در شاخه/پوشهٔ جداگانه انجام شود، نه با وصله‌های سطحی روی نسخهٔ فعلی.

---

## ۲) سه شرط اجباری (متن مالک پروژه، بدون تغییر)

> ### سه شرطی که حتماً باید به توسعه‌دهنده جدید بگویی
>
> * اول گزارش معماری بدهد، بعد کدنویسی کند. اگر از همان ابتدا شروع به تغییر فایل‌ها کرد، ممکن است دوباره فقط UI را دستکاری کند.
>
> * قبل از ادعای تکمیل، درخواست‌های شبکه را بررسی کند. باید مشخص شود پیام، مخاطب، فایل و ری‌اکشن واقعاً از شاد دریافت و به شاد ارسال می‌شوند.
>
> * نسخه قبلی را حفظ کند. پروژه جدید باید در شاخه یا پوشه جداگانه ساخته شود تا نسخه فعلی و بکاپ از بین نروند.

---

## ۳) محدودیت فنی مهم (متن مالک پروژه، بدون تغییر)

> یک محدودیت فنی مهم هم وجود دارد: سورس عمومی تلگرام، رابط کاربری و اجزای زیادی را آماده دارد، اما مدل داده، شناسه‌ها، عملیات و پروتکل MTProto عمیقاً به تلگرام وابسته‌اند. بنابراین تبدیل کامل آن به شاد یک کار مهندسی جدی است؛ نمی‌توان تضمین کرد همه قابلیت‌های تلگرام معادل مستقیمی در شاد داشته باشند. توسعه‌دهنده باید این تفاوت‌ها را مستند کند و فقط قابلیت‌های واقعاً پشتیبانی‌شده را پیاده‌سازی کند.
>
> معیار اصلی تو باید این باشد: هر چیزی که در صفحه می‌بینی، واقعاً با سرور شاد کار کند؛ نه اینکه فقط ظاهرش وجود داشته باشد.

---

## ۴) خط قرمزها (چکیدهٔ غیرقابل‌مذاکره)

| ممنوع | توضیح |
|---|---|
| دادهٔ ساختگی | هیچ پیام، مخاطب، کاربر، پروفایل، فایل، ری‌اکشن یا شمارندهٔ ساختگی/هاردکد/دموی محلی |
| اتصال پنهان به تلگرام | هیچ درخواست، نشست، کلید API، پروکسی یا fallback تلگرام در مسیر پیام‌رسانی |
| نشانگر اتصال دروغین | وضعیت «متصل» فقط وقتی معتبر است که نشست واقعی شاد برقرار باشد |
| ری‌اکشن تزئینی | ری‌اکشن محلی/انیمیشنی بدون تأیید سرور ممنوع است |
| «انجام شد» بدون شاهد | بدون ضبط ترافیک/لاگ سرور و تست با حداقل دو حساب واقعی، هیچ فازی تمام‌شده اعلام نمی‌شود |
| تغییر ظاهری به‌جای کار مهندسی | تغییر لوگو، صفحهٔ ورود یا رنگ‌ها دستاورد محسوب نمی‌شود |
| ناامن‌سازی برای «کار کردن» | غیرفعال‌کردن امضای دیجیتال، اعتبارسنجی پاسخ، رمزنگاری یا بررسی مجوزها ممنوع |
| بازنویسی مخزن فعلی | کار در شاخهٔ جدید (`arena/ddc3795e-xartelegram` یا شاخه‌ای که مالک تأیید کند) و پوشه/ماژول مستقل؛ مخزن و کامیت مبنا باید دست‌نخورده و قابل بازگشت بمانند |
| افشای راز | هیچ توکن، کد تأیید، کلید خصوصی، اثر انگشت نشست یا keystore در Git/لاگ/چت |

---

## ۵) وضعیت واقعی مخزن امروز (فکت‌های تأییدشده، ۲۶ دسامبر ۲۰۲۶)

این جدول با بازرسی مستقیم همین درخت کد ساخته شده است. اعداد و مسیرها واقعی‌اند.

| مورد | مقدار واقعی |
|---|---|
| کامیت مبنا | `c9706c9cd553133939172c1a487f97b707cf0f80` (تنها کامیت مخزن: «Initial xArtelegram Android source») |
| سورس پایه | Telegram Android رسمی (DrKLO/Telegram) نسخهٔ `13.4.6`، `versionCode` 7421 |
| `applicationId` | `com.xartelegram.app` (`gradle.properties` → `APP_PACKAGE`) |
| SDK | `minSdk 23`، `compileSdk 36`، `targetSdk 36` |
| ابزارها | JDK 21، Gradle wrapper `9.9.2`، AGP `9.5.2`، Kotlin `2.2.10`، NDK `27.2.12479018`، CMake `3.22.1` |
| ABIها | `armeabi-v7a`, `arm64-v8a`, `x86`, `x86_64` |
| حجم کد جاوا | ۲۳۰۵ فایل `.java` زیر `TMessagesProj/src` (از این تعداد، ۸۲۶ فایل در `ui/Components`) و ۶۲۹ فایل درون‌درختی زیر `TMessagesProj/jni` (بدون زیرماژول‌ها) |
| وابستگی‌های native | ۲۸ وابستگی در `deps.lock` پین شده و **هیچ‌کدام در درخت نیستند** (پوشه‌ها غایب‌اند؛ `fetch_deps.sh` لازم است) |
| کد شاد در مخزن | **صفر.** جست‌وجوی `iranlms`، `shad.ir` و کلمهٔ مستقل `shad` هیچ نتیجه‌ای ندارد |
| APK ساخته‌شده | هرگز. `XARTELEGRAM.md` و `AUDIT_STATUS_FA.md` صریحاً می‌گویند build/نصب/ورود/پیام تست نشده است |
| تست روی دستگاه | هرگز |
| لایهٔ MTProto در درخت | `TMessagesProj/jni/mtproto-engine/`, `TMessagesProj/jni/td/`, `TMessagesProj/jni/tgcalls/` (پین‌شده، غایب)، `org/telegram/tgnet/*` (شامل `org/telegram/tgnet/ConnectionsManager.java`)، `TMessagesProj/jni/TgNetWrapper.cpp` |
| اسناد قدیمی موجود | `XARTELEGRAM.md`، `XARTELEGRAM_HANDOFF_FA.txt`، `AUDIT_STATUS_FA.md`، `FIREBASE_SETUP_FA.md`، `README.md` — فقط سابقهٔ تاریخی؛ **مبنای کار جدید نیستند** و نباید حذف شوند |

نکتهٔ مهم برای فاز ۱: درخت فعلی یک کلاینت کامل تلگرام است؛ یعنی «رابط کاربری آماده» به‌طور جدایی‌ناپذیر با `tgnet`/MTProto درهم‌بافته است. کار اصلی پروژه، **برش دادن این درهم‌تنیدگی** است، نه ساختن UI.

---

## ۶) خطاهای بیلد قبلی و مشکلات رفتاری که این بار باید حل شوند

این تنها چیزی است که از تلاش قبلی به ارث می‌رسد.

### ۶٫۱ خطاهای بیلد (وضعیت مستندشده در مخزن)

| # | خطا / مانع | شاهد در مخزن | تکلیف در پروژهٔ جدید |
|---|---|---|---|
| B1 | وابستگی‌های native دریافت نشده‌اند؛ build پیش از کامپایل شکست می‌خورد | هر ۲۸ مسیر `deps.lock` غایب است؛ `verify_source.sh` روی همین موضوع FAIL می‌دهد | مشخص کن پس از حذف MTProto کدام‌یک از ۲۸ وابستگی هنوز لازم است (ffmpeg, boringssl, libvpx, libyuv, opus/opusfile/ogg, dav1d, sqlite, sframe, openh264, libsrtp مفیدند؛ `mtproto-engine`, `td`, `tgcalls`, `voip/webrtc`, `wallet-engine`, `twidget*`, `tlottie`, `tinyasr`, `tinylid`, `libprisma`, `nova-safe` باید توجیه شوند یا حذف شوند) و `deps.lock`/`fetch_deps.sh` را بازنویسی کن |
| B2 | دریافت وابستگی در محیط بیلد قبلی با DNS شکست خورد | `AUDIT_STATUS_FA.md`: «Could not resolve host: github.com» | بیلد باید در CI با شبکهٔ باز و لاگ کامل اجرا شود؛ بیلد محلی بدون شبکه پذیرفته نیست |
| B3 | Android SDK/NDK در محیط بیلد موجود نبود | `AUDIT_STATUS_FA.md` | زنجیرهٔ ابزار در CI نصب و پین شود (`platforms;android-36`, `build-tools;36.0.0`, `ndk;27.2.12479018`, `cmake;3.22.1`) |
| B4 | بیلد به اعتبارنامهٔ **تلگرام** وابسته است | `build.sh` (پرسش `TELEGRAM_API_ID/HASH`)، `.github/workflows/build.yml` (قدم `Check credentials`)، `local.properties.example`، `BuildVars.java` | در پروژهٔ نهایی، بیلد **نباید** هیچ اعتبارنامه یا کلید تلگرام بخواهد. این وابستگی باید با پیکربندی شاد جایگزین شود یا کاملاً حذف شود |
| B5 | نبود `google-services.json` → FCM پیکربندی نشده | `TMessagesProj_App/build.gradle` خط ۱۷۶ به بعد؛ `FIREBASE_SETUP_FA.md` | ثبت FCM برای تلگرام باید حذف شود؛ مکانیزم اعلان شاد ابتدا پژوهش و سپس مستند شود (بخش ۸) |
| B6 | keystore انتشار موجود نیست → release قابل تأیید نیست | `.gitignore` و `gradle.properties` | مالک باید keystore بدهد (از کانال امن). کلید/رمز در Git ممنوع |
| B7 | `verify_source.sh` مفروضات قدیمی را assert می‌کند | بررسی `applicationId`، SDK، ABI | اسکریپت باید بر اساس معماری جدید بازنویسی شود، نه دور زده شود |

> اگر لاگ متنی یک بیلد CI ناموفق وجود دارد، آن را به این جدول اضافه کن. در خود مخزن هیچ لاگ کامپایلر ذخیره نشده است، چون بیلد هرگز اجرا نشده.

### ۶٫۲ مشکلات رفتاری گزارش‌شده در تلاش قبلی (که در مشخصات هم آمده‌اند)

| # | مشکل | بخش الزام‌آور در ضمیمهٔ A |
|---|---|---|
| R1 | تقریباً همهٔ گفتگوهای خصوصی «Deleted Account» نمایش داده می‌شدند | §8 |
| R2 | کندی شدید؛ تأخیر غیرقابل‌قبول در رسیدن پیام | §10, §20 |
| R3 | فایل‌ها و پیوست‌ها درست نمایش داده نمی‌شدند | §13 |
| R4 | ری‌اکشن‌ها فقط ظاهری بودند | §12 |
| R5 | فهرست مخاطبین کامل نبود (همهٔ حساب‌ها پوشش داده نمی‌شد) | §9 |
| R6 | خروج ناگهانی حساب و ظاهر شدن صفحهٔ ورود تلگرام | §21 |
| R7 | وابستگی به پروکسی/VPN تلگرام و نشانگر اتصال غیرواقعی | §16 |
| R8 | برندینگ و جریان‌های تلگرام باقی مانده بود | §5, §18 |
| R9 | صندوق ورودی یکپارچهٔ چند-اکانتی واقعی نبود | §7 |

---

## ۷) چیزهایی که توسعه‌دهندهٔ جدید باید از مالک پروژه بگیرد (پیش از فاز ۳)

| # | ورودی لازم | چرا حیاتی است |
|---|---|---|
| I1 | تصمیم مالک دربارهٔ استفاده از رابط برنامه‌نویسی شاد: مستندات رسمی/مجاز دارد یا باید از پروتکل عمومی استخراج‌شده (IranLMS) استفاده شود | جهت کل پروژه و ریسک حقوقی/ToS |
| I2 | حداقل **دو حساب واقعی شاد** (شماره + دسترسی به کد پیامکی) | تست‌های §23 و چند-اکانتی §7 بدون اینها «blocked» است |
| I3 | keystore انتشار + رمزها از کانال امن | ساخت APK امضاشده (§24) |
| I4 | تصمیم دربارهٔ بستهٔ برنامه: `com.xartelegram.app` حفظ شود یا شناسهٔ جدید؟ | §24 |
| I5 | دارایی‌های برند X.Art Shad (آیکون، نام نمایشی، لوگو) و تصمیم دربارهٔ متن حقوقی/افشای غیررسمی بودن | §18, §24 |
| I6 | تصمیم دربارهٔ مکانیزم push (FCM مالک؟ مکانیزم خود شاد؟) | §17 |
| I7 | پذیرش ریسک: اگر شاد قابلیتی (مثلاً 2FA ورود، push واقعی، استیکر متحرک) را پشتیبانی نکند، در سند «محدودیت شناخته‌شده» ثبت می‌شود و «کار می‌کند» ادعا نمی‌شود | §22, §24 |

---

## ۸) نقطهٔ شروع پژوهش پروتکل شاد (منبع عمومی، **نیازمند راستی‌آزمایی مستقیم**)

> ⚠️ همهٔ این بخش «مسیر پیشنهادی پژوهش» است، نه تأیید. قبل از نوشتن هر خط کد، هر ادعا را با درخواست واقعی به سرور شاد بسنج و نتیجه را در گزارش فاز ۳ مستند کن. هیچ endpoint، فیلد یا پارامتر حدسی اضافه نکن.

منبع اصلی موجود: مخزن عمومی **`Esi098/Shad-api`** — کلاینت async پایتون برای `web.shad.ir` بر پایهٔ پروتکل **IranLMS**، استخراج‌شده از باندل Angular وب (نسخهٔ اپ `4.4.26`) و به‌گفتهٔ نویسنده در تاریخ ۶ نوامبر ۲۰۲۶ روی API زنده تأیید شده است. فایل `docs/API.md` این مخزن، کاتالوگ ۱۹۵ متد و جزئیات پاکت و رمزنگاری را دارد. مجوز MIT، غیررسمی و وابسته به شاد نیست.

خلاصهٔ آنچه در آن منبع مستند شده (همه نیازمند بازبینی):

| موضوع | آنچه مستند شده |
|---|---|
| معماری انتقال | شاد REST-per-method نیست: هر عملیات یک `POST` با پاکت JSON و نام متد داخل آن (IranLMS) |
| کشف سرور | `POST https://shgetdcmess.iranlms.ir` با `method:"getDCs"` → `default_api_urls`, `default_sockets`, `storages` (نگاشت `501..926` به `https://shstorageNNN.iranlms.ir/GetFile.ashx`)؛ و `POST https://shservicesbase.iranlms.ir/` با `getBaseInfo` |
| میزبان پیام‌رسانی | `shadmessenger{125,180,152}.iranlms.ir` |
| پاکت | `{api_version:"5"/"6", auth, tmp_session, data_enc, sign}`؛ `data_enc` = AES-256-CBC با IV صفر روی `{method,input,client}` با کلیدی مشتق از توکن؛ `sign` = `base64(RSA-SHA256(data_enc))` |
| ورود | `sendCode` (api_version 6، بدون auth، شماره **بدون `+`**، `send_type:"SMS"`، `public_key` مبهم‌شده) → `phone_code_hash`؛ سپس `signIn` با `phone_code_hash`+`phone_code` → توکن ۳۲ کاراکتری رمزشده با RSA-OAEP(SHA-1)؛ سپس `registerDevice` **الزامی** (بدون آن همهٔ متدها `ERROR_ACTION: NOT_REGISTERED`) |
| به‌روزرسانی‌ها | WebSocket: `wss://shsocket{5,1,13}.iranlms.ir:80`، `Origin: https://web.shad.ir`، اولین پیام `{api_version:"5", auth, data:"", method:"handShake"}`، سپس پینگ `{}` و پوش سرور؛ علاوه بر آن متدهای state-based مثل `getChatsUpdates` و `getMessagesUpdates` |
| پیام و چت | `getChats` (با `start_id`/`has_continue`)، `getChatsByID` (`object_guids`)، `getMessages`، `getMessagesInterval`، `getMessagesByID`، `sendMessage`، `editMessage`، `deleteMessages`، `forwardMessages`، `seenChats`، `setPinMessage` |
| ری‌اکشن | متدهای `getAvailableReactions`, `getMessageReactions`, `actionOnMessageReaction`, `getChatReaction` وجود دارند → ری‌اکشن در سمت سرور پشتیبانی می‌شود (جزئیات فیلدها باید استخراج و تست شود) |
| مخاطب و هویت | `getContacts` (صفحه‌بندی)، `getUserInfo` (`user_guid`)، `getContactsUpdates`، `getAbsObjects`، `getObjectByUsername` |
| گروه/کانال | گروه: `addGroup`, `getGroupInfo`, `getGroupAllMembers`, `joinGroup`, `leaveGroup`, `editGroupInfo`, `setGroupAdmin`, `banGroupMember`, … / کانال: `addChannel`, `getChannelInfo`, `getChannelAllMembers`, `joinChannelByLink`, `editChannelInfo`, `setChannelAdmin`, … |
| جست‌وجو | `searchChatMessages`, `searchGlobalMessages`, `searchGlobalObjects`, `searchSelection` |
| فایل | `requestSendFile` → `upload_url`,`id`,`access_hash_send`,`dc_id`؛ آپلود چانکی (۱۳۱۰۷۲ بایت) با هدرهای `access-hash-send`,`auth`,`file-id`,`part-number`,`total-part`,`chunk-size`؛ دانلود از `storages[dc_id]` با `access-hash-rec`,`auth`,`file-id`,`start-index`,`last-index` |
| محدودیت فایل | سقف ۱۰۰ MiB؛ پسوندهای مسدود `.apk .bin .gz .7z .exe .iso .dmg .msi .jar .sh .bat` |
| 2FA | مدیریت کامل 2FA مستند شده، اما **ورود با 2FA** در آن کلاینت پیاده‌سازی نشده — این یک ریسک باز برای §6 است |
| نشست‌ها | `getMySessions`, `terminateSession`, `terminateOtherSessions`, `getUnconfirmedSessions` |

هشدارهای لازم:

- این منبع، **کلاینت وب** را توصیف می‌کند. اپ اندروید شاد یک بیلد متفاوت است؛ ممکن است فیلدها/نسخه‌ها فرق کند. قبل از اتکا، رفتار اپ اندروید را جدا بررسی کن.
- پروتکل می‌تواند بدون اطلاع تغییر کند؛ لایهٔ adapter باید نسخه‌پذیر و قابل‌به‌روزرسانی باشد و خطاها را دقیق گزارش کند، نه اینکه سکوت کند.
- استفاده از رابط استخراج‌شدهٔ غیررسمی ممکن است با شرایط استفادهٔ شاد سازگار نباشد؛ **تصمیم آن با مالک است (ورودی I1)**، و باید در سند محدودیت‌ها ثبت شود.
- هرگز امضای دیجیتال، اعتبارسنجی پاسخ، رمزنگاری یا بررسی مجوز را برای «کار کردن» غیرفعال نکن.

---

## ۹) روال کار، خروجی هر فاز و قالب گزارش

فازها همان ۱۱ فاز ضمیمهٔ A (§25) هستند. قواعد اجرایی:

1. **گزارش قبل از کد.** خروجی فاز ۱ یک سند معماری است: نقشهٔ وابستگی UI ↔ سرویس‌های تلگرام، نقاط فرار از MTProto، فهرست کامپوننت‌های قابل‌استفادهٔ مجدد، و طرح لایهٔ Shad. تا تأیید مالک، هیچ فایلی ویرایش نمی‌شود.
2. **یک شاخهٔ کاری، یک نسخهٔ سالم.** کار در شاخهٔ جدید؛ مخزن و کامیت مبنا دست‌نخورده؛ قبل از هر تغییر بزرگ یک تگ/بکاپ.
3. **بیلد پس از هر فاز.** اگر فازی بیلد نمی‌شود، فاز بعد شروع نمی‌شود.
4. **کامیت‌های تمیز و کوچک** با پیام‌های گویا؛ هر کامیت باید بتواند توضیح دهد کدام بخش از کدام الزام را محقق می‌کند.
5. **گزارش پایان فاز** با این قالب:

```
فاز: N
تغییرات: فهرست فایل‌های افزوده/تغییرکرده/حذف‌شده
اتصال‌ها: کدام عملیات به کدام متد شاد وصل شد (نام متد + مسیر فراخوانی)
شواهد شبکه: درخواست/پاسخ واقعی (بدون توکن و بدون دادهٔ شخصی)، یا logcat فیلترشده
بیلد: خروجی موفق + sha256 فایل APK/AAB
تست‌ها: PASS / FAIL / BLOCKED / NOT TESTED برای هر مورد مرتبط در §23
محدودیت‌ها: هر چیزی که شاد پشتیبانی نمی‌کند و چرا (با شاهد)
کارهای باقی‌مانده: …
```

6. **ممنوعیت ادعای پیشرفت بدون شاهد.** جمله‌هایی مثل «ری‌اکشن پیاده شد» بدون پاسخ تأییدشدهٔ `actionOnMessageReaction` از سرور، ارزش صفر دارند.

---

## ۱۰) تعریف «انجام‌شده» + جدول شواهدی که باید پر شود

جدول زیر باید در پایان پروژه با شاهد پر شود. ستون «شاهد مورد قبول» همان چیزی است که مالک برای پذیرش می‌خواهد:

| # | الزام (از §26) | شاهد مورد قبول |
|---|---|---|
| 1 | احراز هویت از طریق شاد | جریان کامل `sendCode`→`signIn`→`registerDevice` با شمارهٔ واقعی + لاگ بدون راز |
| 2 | نشست واقعی شاد پایدار | بازیابی نشست پس از kill فرایند و پس از ری‌استارت دستگاه |
| 3 | کاربران واقعی با نام درست | `getUserInfo`/`getAbsObjects` + عدم نمایش «Deleted Account» برای کاربر موجود |
| 4 | مخاطبین همهٔ حساب‌ها | شمارش واقعی هر حساب در برابر کل فهرست یکپارچه + مالکیت حساب روی هر رکورد |
| 5 | همهٔ گفتگوهای همهٔ حساب‌ها | `getChats` با صفحه‌بندی کامل برای هر حساب |
| 6 | تاریخچهٔ واقعی پیام | `getMessages`/`getMessagesInterval` با صفحه‌بندی صعودی |
| 7 | دریافت پیام جدید با مکانیزم update شاد | شاهد WebSocket/handShake + پیام بدون refresh |
| 8 | ارسال از حساب درست | `sendMessage` روی همان `auth` حساب مالک گفتگو |
| 9 | پاسخ/ویرایش/حذف/فوروارد/ری‌اکشن | پاسخ تأییدشدهٔ سرور برای هر عملیات |
| 10 | آپلود/دانلود واقعی رسانه | `requestSendFile` + چانک‌ها + بایت‌به‌بایت برابر فایل مقصد |
| 11 | گروه و کانال واقعی | `getGroupInfo`/`getChannelInfo` + ارسال پیام در حد مجوز |
| 12 | همگام‌سازی چند-اکانتی | دو حساب همزمان، قطع یکی، دیگری سالم |
| 13 | بازیابی پس از قطع شبکه | قطع/وصل + جبران updateهای ازدست‌رفته بدون تکرار پیام |
| 14 | بدون خروج غیرمنتظره | سناریوی خطای شبکه در حین sync → نشست حفظ شود |
| 15 | بدون وابستگی سرور تلگرام | جدول کامل مقاصد شبکه + `grep` روی کل درخت که هیچ مقصد/کلید تلگرام در مسیر پیام نمانده |
| 16 | حفظ رابط کاربری تلگرام | اسکرین‌شات جریان‌های اصلی + عدم طراحی مجدد |
| 17 | بدون پروکسی/VPN تلگرام | اجرا روی شبکهٔ دارای دسترسی مستقیم به شاد؛ گزارش دقیق اگر شبکه مسدود است |
| 18 | APK قابل نصب و تست‌شده | APK + sha256 + کامیت دقیق + لاگ بیلد + گزارش تست دستگاه |

هر ردیف با یکی از چهار وضعیت `PASS`، `FAIL`، `BLOCKED` (با دلیل بیرونی) یا `NOT TESTED` علامت‌گذاری شود. «PASS» بدون شاهد، خودکار به `FAIL` تبدیل می‌شود.

---

## ۱۱) Summary for the receiving engineer (English)

- **Goal:** a real, complete, unofficial **Shad** Android client that keeps the mature Telegram-Android UI (this repo, `13.4.6`, package `com.xartelegram.app`) but has **no** Telegram backend in any path: no MTProto, no Telegram auth, no Telegram proxies, no Telegram credentials, no silent fallback.
- **Hard rules:** no mock data, no cosmetic success, no disabled security checks, no invented endpoints, no "done" claim without real network evidence. If Shad does not support something, document the limitation instead of faking it.
- **Process (mandatory order):** (1) full repository audit + dependency map + architecture report → owner approval; (2) isolate reusable UI from Telegram networking; (3) Shad service layer + stable app-level models; (4) auth + durable multi-account sessions; (5) unified inbox, identity resolution, contacts, history; (6) real-time updates/sync; (7) messaging, reactions, media; (8) groups, channels, search, notifications; (9) remove remaining Telegram backend deps; (10) performance/security/stability; (11) release APK. **Build after every phase**; work in a separate branch/folder; never touch the previous version.
- **Known state of this tree:** the Telegram source is intact and complete, but **all 28 pinned native dependencies are absent**; the build has **never** run; there is **zero Shad code** here. The old build expected Telegram API credentials and Firebase config — both must disappear.
- **Protocol starting point (verify, do not trust):** the public, MIT-licensed `Esi098/Shad-api` project + its `docs/API.md` document the IranLMS transport used by `web.shad.ir` (envelope `{api_version, auth, data_enc, sign}`, AES-256-CBC `data_enc`, RSA-SHA256 signature, RSA-OAEP(SHA-1) token, `sendCode`/`signIn`/`registerDevice` auth, `getDCs` discovery, `shadmessenger*` API hosts, `wss://shsocket*` updates, chunked file transfer, 100 MiB limit) and list ~195 methods including reactions, groups, channels and search. The documented login is for the **web** client; the Android app may differ. Re-verify everything live before implementing, and record the evidence.
- **Acceptance:** all 18 items in §26 with evidence; a device-tested release APK; a network-destination audit proving Telegram is not contacted for messaging.
- **The authoritative specification is Appendix A of this file and must be followed in full.**

---

## ضمیمهٔ A — مشخصات مهندسی (متن اصلی، بدون تغییر)

# MASTER ENGINEERING SPECIFICATION
# BUILD A COMPLETE UNOFFICIAL SHAD CLIENT USING AN EXISTING TELEGRAM CLIENT CODEBASE

## 1. PROJECT VISION AND PRIMARY OBJECTIVE

I want to build a fully functional, unofficial Shad messaging client using an existing, publicly available, unofficial Telegram Android client as the starting codebase.

This is NOT a request to create a Telegram application with a different logo, a Shad login screen, or a visual demonstration of Shad functionality.

This is a complete messaging-client backend replacement and integration project.

The existing Telegram client should be used as a mature foundation for its user interface, navigation, conversation screens, message components, media viewers, animations, settings layout, interaction patterns, and other reusable client-side components.

However, Telegram's networking, authentication, account management, messaging protocol, server communication, data synchronization, and Telegram-specific backend behavior must be replaced with a genuine Shad integration.

The final application must communicate with Shad services for all supported messaging functionality.

The application should look and feel like a mature Telegram Android client, but its identity, accounts, data, messages, contacts, conversations, groups, channels, media, and backend operations must belong to Shad.

The purpose is to reuse an already developed and publicly available messaging interface instead of spending months recreating an interface that already exists.

I do not want a new iPhone-style redesign, an experimental Liquid Glass interface, or an entirely different messaging layout.

Use the existing Telegram client's established Android interface and interaction design as the foundation. Preserve its familiar layout and behavior wherever technically appropriate.

The objective is to replace the messaging service behind the interface, not to redesign the interface.

## 2. FIRST REQUIREMENT: COMPLETE SOURCE CODE AUDIT

Before modifying anything, inspect the entire repository.

Do not begin with random patches.

Identify:

1. The application's actual entry points.
2. The main activity and navigation architecture.
3. Authentication and account management modules.
4. Telegram networking and MTProto implementation.
5. Telegram API models and serialization.
6. Conversation and message controllers.
7. Contact synchronization.
8. User and chat profile resolution.
9. Group and channel management.
10. Media upload and download.
11. Message update and synchronization mechanisms.
12. Notification services.
13. Background services and workers.
14. Proxy and connection configuration.
15. Local databases and caches.
16. Message storage and account-specific state.
17. File handling and media viewers.
18. Reactions and interactive message features.
19. Calls and voice-related components, if present.
20. Build configuration, dependencies, signing, and release workflows.

Produce a complete dependency map showing which interface components depend on which Telegram-specific services.

Identify every place where Telegram-specific assumptions are embedded in the application.

Do not assume that changing the login screen or replacing API URLs is sufficient.

The entire codebase must be audited, including native Android code, Java/Kotlin, C/C++, libraries, background services, networking code, and any embedded protocol implementation.

## 3. ARCHITECTURE: SEPARATE THE USER INTERFACE FROM THE MESSAGING BACKEND

The most important architectural requirement is a clean separation between the existing Telegram-derived user interface and the messaging backend.

Create a service-independent client architecture.

The UI must not directly depend on Telegram MTProto objects, Telegram server responses, Telegram account identifiers, or Telegram-specific database structures.

Introduce a dedicated Shad service integration layer.

A suitable architecture should contain components such as:

- MessagingService
- ShadService
- AuthenticationRepository
- AccountRepository
- ConversationRepository
- MessageRepository
- ContactRepository
- UserRepository
- GroupRepository
- ChannelRepository
- MediaRepository
- ReactionRepository
- NotificationRepository
- SyncManager
- ConnectionManager
- LocalStorage
- AccountSessionManager

These are architectural responsibilities, not mandatory class names.

Define stable application-level models for:

- User
- Account
- Contact
- Conversation
- Message
- MessageAttachment
- MessageReaction
- Group
- Channel
- MessageStatus
- MediaFile
- Notification
- Session
- ChatParticipant

Create adapters that translate actual Shad responses into these application-level models.

The UI must consume these models instead of depending directly on Telegram data structures.

Do not create fake Telegram responses to make existing screens appear functional.

Do not simulate a Shad backend by populating Telegram models with invented data.

Every displayed item must originate from actual Shad data or clearly identified local application state.

## 4. COMPLETE SHAD BACKEND INTEGRATION

The application must use genuine Shad services and supported communication mechanisms.

Study the actual Shad client implementation, authorized protocol documentation, existing Shad libraries, and verified request/response formats.

Reuse established and verified Shad implementations wherever possible.

Do not invent API endpoints, request structures, cryptographic parameters, response fields, or undocumented protocol behavior.

Implement the required functionality through a dedicated Shad adapter.

The adapter must handle:

- Authentication
- Session creation
- Session persistence
- Account information
- User information
- Contacts
- Conversations
- Message history
- New incoming messages
- Outgoing messages
- Message acknowledgements
- Message updates
- Media
- Groups
- Channels
- Reactions
- Message editing
- Message deletion
- Message forwarding
- Read states
- Search
- Notifications
- Account synchronization

All protocol-specific cryptographic operations must follow the actual Shad protocol requirements.

Never disable signature verification, response validation, encryption, or security checks to make an operation appear successful.

If a feature is unsupported by the available Shad interface, document that limitation rather than pretending it works.

## 5. REMOVE TELEGRAM SERVER DEPENDENCIES COMPLETELY

The final application must not depend on Telegram servers for messaging functionality.

Inspect and remove all unnecessary Telegram-specific backend dependencies, including:

- MTProto connections
- Telegram authentication
- Telegram login flows
- Telegram API requests
- Telegram account sessions
- Telegram proxy connections
- Telegram data synchronization
- Telegram contact resolution
- Telegram message retrieval
- Telegram media endpoints
- Telegram notification dependencies
- Telegram-specific background network operations

Preserve reusable interface components and general-purpose libraries when appropriate.

Do not blindly delete all code containing the word Telegram. Some existing components may be useful for the interface.

The goal is to remove Telegram backend behavior while retaining reusable client-side functionality.

There must be no hidden fallback to Telegram.

There must be no situation where a Shad operation silently falls back to Telegram.

There must be no Telegram login screen appearing during normal application use.

There must be no Telegram proxy requirement.

If the application displays a connection status, that status must reflect the actual Shad connection, not a Telegram connection or a locally simulated status.

Provide a network dependency audit showing the actual services contacted by the application.

## 6. AUTHENTICATION AND ACCOUNT MANAGEMENT

Implement genuine Shad authentication.

The application must support the actual authentication flow provided by Shad.

Requirements:

- Phone-number entry where required.
- Verification-code submission.
- Additional authentication steps where required.
- Secure session creation.
- Secure session persistence.
- Session restoration after application restart.
- Session expiration handling.
- Logout.
- Account removal.
- Account switching.
- Multiple independent Shad accounts.
- Independent connection status for each account.
- Independent synchronization for each account.
- Recovery after network interruption.

The application must never confuse Telegram authentication with Shad authentication.

Do not show a Telegram login screen at any point in the Shad application.

If a session expires, show an accurate Shad authentication error and allow the user to recover the account.

Do not randomly log users out because of a background synchronization failure.

Do not erase a valid session when a temporary network request fails.

Use secure Android storage for sensitive session material.

Never write verification codes, access tokens, private keys, session credentials, or other secrets into application logs or Git.

## 7. REAL MULTI-ACCOUNT INTEGRATION

Multi-account functionality is a core product requirement.

The application must support multiple real Shad accounts operating simultaneously.

I do not want an application where users must repeatedly switch accounts just to see their messages.

Create one unified messaging experience.

All connected accounts must contribute their data to a shared inbox.

The unified inbox must contain:

- Private conversations from every connected account.
- Group conversations from every connected account.
- Channel conversations from every connected account.
- Incoming messages from every connected account.
- Correct unread counts.
- Correct last-message previews.
- Correct timestamps.
- Correct user identities.

Every conversation and every message must retain its original account identifier.

Every outgoing operation must use the exact account that owns the corresponding conversation.

For example, if a message belongs to Account A, replying to that message must send through Account A even if Account B is currently selected elsewhere.

The same requirement applies to:

- Replies
- Reactions
- Editing
- Deleting
- Forwarding
- Read acknowledgements
- Media uploads
- Group operations
- Channel operations

Never mix sessions, users, messages, or identifiers between accounts.

One account failing must not interrupt the other accounts.

## 8. FIX USER IDENTITY AND THE DELETED ACCOUNT PROBLEM

The current implementation displays most private conversations as Deleted Account.

This is a critical data-model and user-resolution failure.

Investigate the actual cause.

Do not simply change the displayed text.

Implement correct user identity resolution using genuine Shad user information.

The application must correctly resolve:

- User ID
- First name
- Last name
- Display name
- Username, if supported
- Profile photo
- User status, if supported
- Contact information available to the authenticated account

Differentiate between:

1. A genuinely deleted account.
2. A user whose profile has not yet been loaded.
3. A temporary network error.
4. A missing user object in the current response.
5. A user who is not in the local contact list.
6. A user whose profile is temporarily unavailable.

Only display Deleted Account when Shad actually identifies the account as deleted.

Never treat an unsuccessful profile request as proof that the user has been deleted.

Implement a reliable user-resolution repository with caching and background refresh.

Ensure that messages referencing the same user resolve to the same user identity across different conversations.

## 9. COMPLETE CONTACT SYNCHRONIZATION

The current contacts screen does not display all contacts from all connected accounts.

Fix this at the data synchronization level.

Requirements:

- Retrieve contacts from every connected Shad account.
- Display contacts in one unified contact list.
- Preserve the original account ownership of every contact.
- Identify contacts shared by multiple accounts.
- Deduplicate contacts using valid Shad identifiers.
- Preserve account-specific contact metadata.
- Support contact search.
- Support profile opening.
- Support starting a conversation.
- Support refreshing and resynchronizing contacts.
- Handle permission and server errors correctly.

Do not use the Android address book as a replacement for Shad server contacts.

Android contacts may be integrated separately if supported and explicitly enabled, but Shad contacts must remain the source of truth for Shad account contacts.

## 10. REAL-TIME MESSAGING AND INSTANT UPDATES

The current application is extremely slow.

Messages can take an unacceptably long time to appear.

This is not acceptable.

Implement the actual Shad update mechanism.

Investigate the supported protocol and determine whether Shad provides:

- Persistent connections
- Server-pushed updates
- Long polling
- Update streams
- Sequence-based synchronization
- Incremental history retrieval
- Other supported real-time mechanisms

Use the most reliable supported mechanism.

Do not invent WebSocket endpoints or assume Shad supports a technology without verification.

Requirements:

- Incoming messages must appear without manual refresh.
- Conversation previews must update immediately after a valid update is received.
- Unread counters must update correctly.
- Message timestamps must be accurate.
- Read states must synchronize.
- New messages must not appear multiple times.
- Updates must survive temporary network interruptions.
- Reconnection must recover missed updates.
- Background synchronization must not block the UI.
- Opening a conversation must not trigger unnecessary full-history downloads.
- Account synchronization must be independent.

Implement correct sequence handling, deduplication, retry logic, and incremental synchronization according to the actual Shad protocol.

## 11. MESSAGE HISTORY AND CONVERSATION MANAGEMENT

Implement real message history retrieval.

Requirements:

- Load recent messages first.
- Load older messages when scrolling upward.
- Preserve chronological ordering.
- Handle pagination correctly.
- Avoid downloading the same history repeatedly.
- Cache valid message history locally.
- Reconcile local cache with server state.
- Handle deleted messages.
- Handle edited messages.
- Handle forwarded messages.
- Handle replies and quoted messages.
- Preserve sender identity.
- Preserve the originating account.
- Preserve server message identifiers.
- Preserve attachment metadata.

Opening a conversation must be fast.

The application must not freeze while retrieving message history.

Do not show empty conversations when messages exist on the Shad server.

## 12. COMPLETE MESSAGE INTERACTIONS

Implement every interaction that Shad genuinely supports.

This includes:

- Sending text messages.
- Receiving text messages.
- Replying to messages.
- Editing messages.
- Deleting messages.
- Forwarding messages.
- Copying messages.
- Selecting multiple messages.
- Pinning messages, if supported.
- Message read status.
- Reactions.
- Reply previews.
- Message context menus.
- Message timestamps.
- Sender information.
- Delivery and sending states.
- Failed message retry.
- Correct handling of server acknowledgements.

### Reactions

Reactions are a mandatory requirement.

Implement real Shad reactions, not visual-only emoji overlays.

The reaction system must:

- Retrieve available reactions from Shad.
- Display actual reaction counts.
- Display the user's existing reaction.
- Send reaction changes through the correct Shad account.
- Receive reaction updates from the server.
- Update the message interface immediately after confirmed state changes.
- Handle removal of a reaction.
- Handle unsupported reactions correctly.

Never show a reaction as successfully sent unless the server confirms the operation or the client clearly marks it as pending.

If Shad does not support a particular reaction operation, document the limitation.

## 13. COMPLETE MEDIA AND FILE SUPPORT

The current application does not properly display files and attachments.

This must be investigated and implemented.

Use Shad's real media transfer mechanisms.

Support all media categories actually available through Shad, including:

- Images
- Videos
- Voice messages
- Audio files
- Documents
- Other supported attachments
- Stickers
- Animated media, where supported

Requirements:

- Display media previews.
- Download media.
- Upload media.
- Display filenames.
- Display file sizes.
- Display MIME types where available.
- Display download and upload progress.
- Resume transfers where supported.
- Handle transfer failures.
- Retry failed transfers.
- Open supported documents.
- Play supported audio and video.
- Display image galleries.
- Preserve media metadata.
- Handle thumbnails.
- Use secure local caching.
- Avoid downloading large media files unnecessarily.

A message containing a file must never be rendered as an empty message merely because the attachment object was not mapped correctly.

Do not use fake attachment previews.

Do not replace real Shad media URLs or identifiers with Telegram file identifiers.

## 14. GROUPS AND CHANNELS

Implement real Shad group and channel functionality where supported.

Requirements:

- Retrieve groups.
- Retrieve channels.
- Display group and channel names.
- Display profile photos.
- Display participant information.
- Display message history.
- Send messages.
- Receive updates.
- Display correct permissions.
- Display membership status.
- Display available administrative actions.
- Support joining and leaving where permitted.
- Support group and channel creation where Shad allows it.
- Support editing group information where permitted.
- Support pinned messages where available.
- Support member management according to actual permissions.

Never display Telegram groups or Telegram channels as if they were Shad conversations.

## 15. SEARCH

Implement real search using the supported Shad mechanisms.

Support:

- Searching conversations.
- Searching users.
- Searching contacts.
- Searching messages.
- Searching groups and channels.
- Searching within a conversation, if supported.

Use local indexes for appropriate cached data and server-side search where required.

Search must not freeze the main thread.

Results must preserve their original account and conversation identifiers.

## 16. NETWORKING, PROXY, VPN, AND CONNECTION STATUS

The current implementation still behaves as though it depends on Telegram proxy infrastructure.

This must be fully investigated.

The final application must use the actual Shad connection path.

Requirements:

- No Telegram proxy configuration.
- No MTProto connection dependency.
- No Telegram server fallback.
- No Telegram authentication endpoint.
- No Telegram-specific network service.
- Accurate Shad connection status.
- Independent connection status for each account.
- Correct reconnect behavior.
- Network error classification.
- DNS and TLS error reporting.
- Secure communication.
- Proper request timeouts.
- Exponential backoff where appropriate.
- No unnecessary network requests.

The app must not falsely show Connected when the Shad service is unavailable.

The app must not falsely show Disconnected when a valid Shad session is active.

The application should work without a VPN when the user's network has direct access to Shad services.

Do not assume that disabling a proxy automatically makes the application independent of VPN infrastructure.

Inspect every actual network destination and identify the reason for any remaining dependency.

If the user's network blocks Shad services, report that accurately rather than attempting to bypass network restrictions.

## 17. NOTIFICATIONS AND BACKGROUND EXECUTION

Implement real notifications for incoming Shad messages.

Requirements:

- Notifications from all connected accounts.
- Correct sender names.
- Correct conversation names.
- Correct message previews according to privacy settings.
- Correct notification grouping.
- Correct unread counters.
- Correct notification navigation.
- Independent account identification.
- Background synchronization where supported.
- Reliable recovery after process recreation.
- No Telegram notification service.

Respect Android background execution restrictions.

Do not claim guaranteed real-time background delivery if the Shad protocol or Android execution limits do not support it.

## 18. USER INTERFACE: REUSE THE EXISTING TELEGRAM CLIENT

I explicitly want the existing Telegram Android interface as the starting point.

Do not waste time creating a new design.

Preserve the existing client's established:

- Main conversation list.
- Conversation screen.
- Message bubbles.
- Message selection.
- Reply interface.
- Message context menu.
- Media viewer.
- Image gallery.
- Video player.
- Audio player.
- File viewer.
- Contact list.
- Profile screen.
- Group interface.
- Channel interface.
- Search interface.
- Settings layout.
- Navigation.
- Animations.
- Keyboard behavior.
- Scrolling behavior.
- Accessibility behavior.

Make the necessary changes so that all screens consume Shad data.

Replace Telegram branding with X.Art Shad branding.

Remove Telegram logos, names, Telegram login screens, Telegram connection indicators, and Telegram-specific settings that no longer make sense.

Do not redesign the application into an iPhone-style interface.

Do not introduce a completely different navigation system.

The existing Telegram interface is the visual foundation. The Shad integration is the engineering work.

## 19. LOCAL DATABASE AND DATA CONSISTENCY

Create a reliable local persistence layer.

It must store and manage:

- Accounts
- Sessions
- Users
- Contacts
- Conversations
- Messages
- Attachments
- Reactions
- Groups
- Channels
- Read states
- Synchronization cursors
- Pending operations

Every record must be associated with the correct account.

Implement database migrations.

Avoid accidental data loss.

Prevent cross-account data contamination.

Use stable identifiers.

Use transactional updates where necessary.

Handle conflicts between local pending operations and server-confirmed state.

Do not treat local cache as authoritative when server state is available.

## 20. PERFORMANCE AND MEMORY MANAGEMENT

The current application is unacceptably slow.

Performance must be treated as a core requirement.

Investigate:

- Excessive API requests.
- Repeated history downloads.
- Inefficient JSON parsing.
- Blocking network operations.
- Main-thread database operations.
- Unnecessary object creation.
- Image decoding.
- Media loading.
- RecyclerView or equivalent list performance.
- Database indexing.
- Cache invalidation.
- Multiple account synchronization overhead.
- Memory leaks.
- Background service lifecycle.

Use appropriate pagination, caching, batching, background dispatchers, image loading, database indexes, and incremental updates.

Do not solve performance problems by hiding data or reducing functionality.

The app must remain responsive when multiple accounts are connected.

## 21. ERROR HANDLING AND SESSION STABILITY

The current application sometimes unexpectedly exits an account and displays a Telegram login screen.

This must be fixed at its source.

Investigate:

- Session lifecycle.
- Authentication state transitions.
- Background service recreation.
- Account restoration.
- Database consistency.
- Network timeout handling.
- Invalid response handling.
- Activity recreation.
- Process death.
- Token expiration.
- Race conditions between account synchronization tasks.

Temporary network failures must not erase valid sessions.

A failed request must not automatically log out the user.

A background synchronization error must not redirect the application to a Telegram login screen.

If reauthentication is genuinely required, display the Shad authentication flow and preserve other connected accounts.

Provide useful error messages without exposing secrets.

## 22. SECURITY AND PROTOCOL CORRECTNESS

Security is mandatory.

- Use genuine Shad protocol behavior.
- Preserve cryptographic verification.
- Preserve authentication checks.
- Preserve server response validation.
- Protect stored credentials and sessions.
- Never log private keys or authentication secrets.
- Never hardcode account credentials.
- Never bypass server permissions.
- Never forge server responses.
- Never fabricate successful operations.
- Never disable security checks to make tests pass.

Use authorized and verified Shad interfaces.

Do not assume undocumented endpoints or protocol fields.

If a capability requires an unavailable or undocumented server operation, report that limitation.

## 23. TESTING REQUIREMENTS

Do not rely only on successful compilation.

Do not rely only on unit tests.

Do not claim that a feature works merely because its interface is visible.

Perform integration tests against real Shad accounts and real Shad services.

Use at least two independent Shad accounts.

Test the following:

### Authentication
- Login.
- Session persistence.
- Application restart.
- Account switching.
- Multiple accounts.
- Logout.
- Session expiration.
- Temporary network interruption.

### Messaging
- Send text.
- Receive text.
- Reply.
- Edit.
- Delete.
- Forward.
- Copy.
- Read status.
- Reactions.
- Message history.
- Message synchronization.

### Media
- Receive images.
- Send images.
- Receive videos.
- Send videos.
- Receive documents.
- Send documents.
- Receive voice messages.
- Play supported audio.
- Download and upload progress.
- Transfer failure and retry.

### Contacts and identity
- Retrieve all available contacts.
- Resolve real user names.
- Resolve profile photos.
- Distinguish deleted accounts from unavailable profiles.
- Deduplicate contacts.
- Display account ownership.

### Groups and channels
- Retrieve groups.
- Retrieve channels.
- Display messages.
- Send messages where permitted.
- Receive updates.
- Check permissions.

### Real-time synchronization
- Receive a message while the conversation is open.
- Receive a message while another account is selected.
- Receive messages from multiple accounts.
- Recover after losing connectivity.
- Recover missed updates.
- Avoid duplicate messages.

### Networking
- Verify actual Shad network destinations.
- Verify that Telegram servers are not used for messaging.
- Verify that no Telegram login flow appears.
- Test without a VPN on a network that can directly access Shad.
- Verify correct Shad connection indicators.

### Stability
- Repeated application restarts.
- Background and foreground transitions.
- Multiple connected accounts.
- Long-running sessions.
- Large conversation histories.
- Large media transfers.

Record actual results.

Clearly distinguish between passed, failed, blocked, and not tested.

## 24. BUILD AND RELEASE

Deliver a working Android release APK.

Requirements:

- Correct application name: X.Art Shad.
- Correct package identity according to the existing project configuration.
- Correct application icon and branding.
- Release build.
- No debug-only dependencies.
- No mock services.
- No hardcoded secrets.
- No accidental Telegram backend dependencies.
- Installation test on a real Android device.
- Application launch test.
- Login test.
- Multi-account test.
- Messaging test.

Preserve the project's existing signing configuration and do not expose signing secrets.

Provide:

- APK artifact.
- Exact Git commit.
- Build workflow URL.
- Build logs.
- List of modified files.
- Dependency changes.
- Test report.
- Known limitations.

## 25. DEVELOPMENT PROCESS

Do not perform a massive blind rewrite without understanding the repository.

Work in clear engineering phases.

Phase 1: Full repository audit and architecture report.

Phase 2: Identify reusable Telegram UI components and isolate them from Telegram networking.

Phase 3: Implement the Shad service adapter and core data models.

Phase 4: Implement authentication and stable multi-account sessions.

Phase 5: Implement unified inbox, user resolution, contacts, and conversation history.

Phase 6: Implement real-time updates and synchronization.

Phase 7: Implement messaging operations, reactions, and media.

Phase 8: Implement groups, channels, search, and notifications.

Phase 9: Remove remaining Telegram backend dependencies.

Phase 10: Performance, security, and stability testing.

Phase 11: Release APK and complete verification.

Build after every major phase.

Do not continue building on top of a broken phase.

Keep changes isolated in the designated repository.

Do not modify unrelated projects or directories.

Maintain clean Git commits.

Never overwrite the original repository without a verified backup.

## 26. DEFINITION OF DONE

This project is NOT complete when:

- The Shad login screen works.
- The application displays a Shad logo.
- The application compiles.
- A conversation list appears.
- A message bubble is visible.
- A reaction emoji appears locally.
- A file icon is displayed.
- A connection indicator says Connected.

These are not sufficient acceptance criteria.

The project is complete only when the actual Shad backend powers the corresponding functionality.

The final application must:

1. Authenticate through Shad.
2. Maintain genuine Shad sessions.
3. Display real users with correct names.
4. Display real contacts from every connected account.
5. Display all available conversations from every connected account.
6. Retrieve real message history.
7. Receive new messages through the supported Shad update mechanism.
8. Send messages through the correct Shad account.
9. Perform real replies, edits, deletions, forwarding, and reactions where supported.
10. Upload and download actual Shad media.
11. Display real groups and channels.
12. Maintain reliable multi-account synchronization.
13. Recover correctly after network interruptions.
14. Avoid unexpected logouts.
15. Avoid Telegram server dependencies for messaging.
16. Preserve the existing Telegram-derived user interface.
17. Work without a Telegram proxy or Telegram VPN dependency.
18. Provide an installable and tested Android APK.

## 27. FINAL INSTRUCTION

I do not want another superficial update.

I do not want a fake Shad client.

I do not want a Telegram client with a Shad login screen.

I do not want mock messages, fake contacts, local-only reactions, fake connection indicators, or hardcoded user profiles.

I want the existing public Telegram Android client to serve as the ready-made interface foundation, while its entire messaging backend is replaced with genuine Shad integration.

Reuse the mature interface. Replace the backend. Implement every supported feature properly.

If the existing source code contains a feature that is already implemented in the UI, connect that feature to the correct Shad operation instead of rebuilding its appearance.

If Shad does not support a feature, explain exactly why and what the closest supported behavior is.

Do not claim success without real server-side verification.

The final deliverable must be a complete, stable, fast, multi-account unofficial Shad client that feels like the original Telegram Android experience but actually communicates with Shad.

**The objective is a real Shad-powered messaging application, not a Telegram clone with cosmetic modifications.**
