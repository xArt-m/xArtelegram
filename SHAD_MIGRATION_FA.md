# نقشهٔ مهاجرت xArt Sh — از کلاینت تلگرامِ تغییرنام‌یافته به کلاینت واقعی شاد

این سند نتیجهٔ **فاز ۱ و ۲** دستور اصلاحیهٔ اجباری است (بازرسی کامل سورس +
نقشهٔ مهاجرت) و وضعیت واقعی هر فاز را نسبت به مشخصات می‌گوید. هیچ موردی
«تکمیل‌شده» اعلام نشده مگر جایی که کدش در این شاخه نوشته و بررسی شده است.

هویت نهایی (Part 27): نام **xArt Sh**، نسخهٔ **1.05**، کد نسخهٔ **105**
(در flavor ‏`afat`: ‏`10*10+5` — رقم flavor در `TelegramBuildAppPlugin`
از 9 به 5 تغییر کرد)، پکیج **`com.xart.sh.manager`**.

## وضعیت صادقانهٔ تست

در این محیط (sandbox) **JDK/Android SDK/NDK و حساب واقعی شاد و دستگاه
وجود ندارد** و شبکه فقط به چند هاست محدود است؛ پس **APK ساخته و روی
دستگاه تست نشده است** — دقیقاً مثل وضعیت قبلی پروژه. چیزی که انجام شده:

- منطق خالص رمزنگاری و نرمال‌ساز شماره با ترنسلیتریشن پایتون در برابر
  پیاده‌سازی مرجع (`MEH2RAB/maxrubika`, `Cipher`) اعتبارسنجی شد:
  ‏`decodeAuth` و `passphrase` و `secretV5` روی صدها بردار تصادفی برابر،
  و AES round-trip پاس شد (یک اختلاف اولیه در شیفت حروف `secretV5`
  پیدا و اصلاح شد).
- همهٔ فایل‌های Java ـی تغییرکرده/جدید با parser نحوی (javalang) parse
  شدند؛ تنها فایل ناموفق `MessagesController.java` است که در نسخهٔ HEAD
  هم با همین parser ناموفق است (محدودیت parser، نه خطای تغییر جدید —
  diff آن فقط ۵ خط است).
- Build کامل APK باید روی ماشین لینوکسی با `bash build.sh` طبق
  `XARTELEGRAM.md` انجام شود و بعد تست واقعی با حساب‌های شاد (Part 26).

## فاز ۱ — بازرسی انجام‌شده (اعداد واقعی سورس فعلی)

| یافته | عدد/محل |
|---|---|
| فایل Java | ۲۳۰۲ |
| ارجاع به `MAX_ACCOUNT_COUNT` | ۱۹۵ ارجاع در ۹۴ فایل؛ ۴۷ فایل آرایهٔ ثابت `[MAX_ACCOUNT_COUNT]` دارند؛ `UserConfig.MAX_ACCOUNT_COUNT = 4` و `MAX_ACCOUNT_DEFAULT_COUNT = 3` |
| فایل‌های Stories | ۱۰۹ فایل در `org/telegram/ui/Stories` + ارجاعات پراکنده در DialogsActivity |
| استفاده از ConnectionsManager | ۳۵۹ فایل |
| ارجاع به TLRPC | ۷۸۷ فایل |
| Hyper Island | `XArTelIslandView.java` (۶۰۱ خط) + اتصال در DialogsActivity و ChatActivity + ۴ رشته |
| تیک ساختگی | `XArtFeatures.forceVerified` در `MessagesController.putUser`، `UserConfig.setCurrentUser/loadConfig` + بج مشکی «تیم» در ۵ کامپوننت UI |
| Auto-join تلگرام | `maybeAutoJoinChannels` در LoginActivity و LaunchActivity |
| Proxy | `ProxySettingsActivity`/`ProxyListActivity` و ۲۰ ارجاع |

## فاز ۳–۱۰ — موتور واقعی شاد (این شاخه نوشته شده)

پکیج جدید `org.telegram.messenger.shad` (بدون وابستگی به MTProto):

| فایل | کار |
|---|---|
| `ShadCipher.java` | رمزنگاری پروتکل v6 (خالص، قابل تست): `decodeAuth`، `passphrase`، `secretV5`، AES-CBC، امضای RSA، کلید signIn و رمزگشایی OAEP توکن auth |
| `ShadApiClient.java` | کلاینت per-account: کشف DC از `shgetdcmess.iranlms.ir`، envelope رمز‌شده، `sendCode/signIn/getUserInfo/getChats/getMessages/sendMessage/editMessage/deleteMessages/forwardMessages/setPinMessage/actionOnMessageReaction/seenChats/getChatsUpdates/getMessagesUpdates/requestSendFile` + آپلود/دانلود فایل |
| `SecureSessionStore.java` | ذخیرهٔ رمز‏شدهٔ session با Android Keystore (AES-GCM)؛ هیچ secret ـی plaintext ذخیره نمی‌شود |
| `ShadDatabase.java` | دیتابیس account-scoped: accounts/conversations/messages/templates/meta؛ کلیدها شامل localAccountId؛ آرشیو ۱/۲ به‌صورت متادیتای لوکال؛ dedupe با PK |
| `ShadAccountRegistry.java` | رجیستری **پویا بدون سقف ثابت** (LinkedHashMap + UUID): افزودن/حذف/بازیابی اکانت‌ها، هر اکانت کلاینت مستقل |
| `UnifiedInboxController.java` | صندوق ورودی واحد همهٔ اکانت‌ها، مرتب‌سازی سراسری، جستجو، آرشیوها |
| `ShadSyncEngine.java` | همگام‌سازی با executor مشترک محدود (۲ thread)، حداکثر یک sync همزمان per-account، backoff نمایی |
| `PhoneNumberNormalizer.java` | تشخیص و نرمال‌سازی ارقام فارسی/عربی (۰-۹، ٠-٩) به انگلیسی + استخراج شماره با اعتبارسنجی الگو |
| `QuickReplyManager.java` | قالب‌های عمومی و phone-specific (با متغیر `{phone}`)، CRUD/duplicate/reorder، ارسال حتماً از طریق اکانت مالک گفتگو و فقط بعد از پاسخ سرور |
| `ShadCapabilities.java` | رجیستری قابلیت‌ها (SUPPORTED_BUT_UNTESTED و…) — UI نباید unsupported را working نشان دهد |
| `ShadLoginActivity.java` (در `org.telegram.ui`) | ورود واقعی شاد: شماره ← کد ← (رمز دومرحله‌ای در صورت `SendPassKey`) ← signIn ← ذخیرهٔ session رمز‏شده ← شروع sync همان اکانت |
| `ShadModels.java` | `ConversationKey = accountId + shadChatId`، `MessageKey = accountId + shadChatId + shadMessageId` و مدل‌ها |

اتصال‌های انجام‌شده در اپ: ردیف «Shad accounts» در Settings (viewType 42
← `ShadLoginActivity`)، ثبت Activity در هر ۵ مانیفست، مقداردهی رجیستری و
sync در `ApplicationLoader.onCreate` (try/catch، در نبود اکانت شاد no-op).

## فاز ۱۱ — حذف‌های انجام‌شده در این شاخه

- **Hyper Island**: حذف کامل فایل، اتصال‌ها و رشته‌ها؛ هیچ overlay یا
  background service ـی از آن باقی نمانده.
- **تیک/Premium ساختگی**: `forceVerified` و همهٔ فراخوانی‌ها حذف؛ بج
  مشکی «تیم» از DialogCell، ProfileActivity، ProfileSearchCell،
  ChatAvatarContainer و CheckBoxUserCell حذف شد؛ `XArtFeatures` به دو
  ثابت username خلاصه شد. از این پس تیک فقط از `user.verified` سرور می‌آید.
- **Auto-join کانال‌های تلگرام**: حذف کامل.
- **Stories در لیست گفتگو**: `updateStoriesVisibility` اجباری مخفی و
  `MessagesController.storiesEnabled()` برابر false؛ لیست گفتگو مستقیم
  نمایش داده می‌شود (بدون فضای خالی استوری). کلاس‌های Stories هنوز در
  درخت سورس‌اند ولی از inbox دسترس‌ناپذیرند و موتور شاد آن‌ها را sync نمی‌کند.
- **هویت**: نام/نسخه/پکیج بالا؛ نیاز اجباری به `TELEGRAM_API_ID/HASH`
  برای build حذف شد (فقط هشدار)؛ `verify_source.sh` و `setup_firebase.sh`
  با پکیج جدید به‌روز شدند.

## باقی‌مانده‌های صادقانه (هنوز انجام نشده — نباید تکمیل‌شده حساب شوند)

1. **پل UI تلگرام←شاد**: انجام شد (`ShadUiBridge`). دادهٔ شاد به
   اشیای مصنوعی TLRPC با شناسه‌های محلی پایدار تبدیل و از مسیرهای عادی
   `MessagesStorage`/`MessagesController` تزریق می‌شود تا همان
   DialogsActivity/ChatActivity بدون تغییر ظاهر، صندوق واحد همهٔ اکانت‌ها
   را نشان دهند؛ ارسال/ریپلای/ادیت/حذف/فوروارد/ری‌اکشن/پین/مدیا و
   mark-seen از هوک‌های مرکزی تلگرام به `ShadApiClient` اکانت مالک
   (`ConversationKey`/`MessageKey`) مسیریابی می‌شوند و هیچ‌یک از این
   مسیرها از سرور تلگرام استفاده نمی‌کنند. کامپایل جاوا و ساخت کامل APK
   در CI تأیید شده (run ‏51766162572 موفق). **تست زنده با حساب واقعی و
   روی دستگاه هنوز انجام نشده** — معیار «اینترنت تلگرام قطع، شاد وصل»
   از نظر کد برقرار است ولی تا تست واقعی روی دستگاه، تکمیل‌شده حساب
   نمی‌شود. محدودیت‌های شناخته‌شدهٔ پل: تاریخچهٔ seed شده در هر گفتگو
   ۱۰۰ پیام آخر است (اسکرول به عقبِ بیشتر هنوز به حفرهٔ تلگرامی می‌رسد)،
   آواتار پروفایل‌ها هنوز به آبجکت‌های عکس تلگرام تبدیل نمی‌شوند، و
   نام فرستنده در گروه‌ها ممکن است تا enrichment با `getUserInfo`
   خالی بماند.
2. **سقف اکانت در لایهٔ تلگرام**: `UserConfig`/`AccountInstance` و ۴۷ فایل
   آرایهٔ ثابت هنوز سقف ۴ دارند. موتور شاد سقف ندارد و به آن‌ها وابسته
   نیست، ولی حذف کامل سقف تلگرامی یعنی جایگزینی آرایه‌های ثابت ۴۷ کنترلر
   با رجیستری داینامیک — کاری چندمرحله‌ای که بدون build/test محلی نباید
   نصف‌کاره انجام شود. عدد را صرفاً از ۴ به ۱۰۰ تغییر نداده‌ایم.
3. **حذف کامل کلاس‌های Stories و Proxy و Premium UI تلگرام**: از سطح
   محصول/Inbox حذف شده‌اند، ولی فایل‌هایشان هنوز در سورس‌اند (حذف
   فیزیکی ۱۰۹ فایل Stories و ده‌ها فایل Premium بدون build قابل‌تست
   خطرناک است؛ در فاز Build روی ماشین واقعی انجام شود).
4. **نوتیفیکیشن پس‌زمینه**: موتور sync درون‌فرایندی است و نوتیفیکیشن‌های
   اندرویدی داخل‌فرایندی (با برچسب اکانت مالک و routing درست به گفتگو)
   پیاده شده‌اند، ولی push واقعی پس‌زمینهٔ شاد در مراجع تأیید نشد —
   ادعای «نوتیفیکیشن پس‌زمینه کار می‌کند» نمی‌کنیم. WorkManager/poll
   پس‌زمینه و WebSocket ‏(`get_updates`) فاز بعدی است.
5. **مدیای UI**: انجام شد — فایل‌های attach محلی آپلود و با `file_inline`
   ارسال می‌شوند، مدیای ورودی دانلود و در کش نمایش داده می‌شود، و
   ری‌اکشن فقط بعد از پاسخ موفق سرور در UI اعمال می‌شود (در صورت خطا
   یا نامشخص بودن نگاشت emoji↔reaction_id، تاگل optimistic برگردانده
   می‌شود).
6. **Contacts و تنظیمات حریم‌خصوصی شاد**: متدهای مرجع (`getContacts` و…)
   در رجیستری قابلیت‌ها NOT_IMPLEMENTED علامت خورده‌اند.

## ترتیب ادامهٔ کار (بعد از این شاخه)

1. روی ماشین لینوکسی: `bash build.sh` (JDK 21 + ‏SDK 36 + NDK) و رفع
   خطاهای compile احتمالی؛ سپس حذف فیزیکی Stories/Proxy در همان build.
2. تست زنده با حساب‌های واقعی شاد طبق Part 26 (ورود، بازیابی session،
   دریافت همزمان از چند اکانت، ارسال از اکانت مالک، ری‌اکشن سمت سرور،
   آپلود/دانلود، آرشیو ۱/۲، شمارهٔ فارسی، قالب‌ها، ری‌استارت).
3. پیاده‌سازی پل UI (DialogsActivity یکپارچه + ChatActivity روی شاد) و
   حذف مسیر MTProto از execution path؛ تست نهایی: قطع اینترنت تلگرام،
   شاد در دسترس ← پیام‌رسانی باید ادامه داشته باشد.
4. نوتیفیکیشن پس‌زمینه + WebSocket updates.

## مجوز

سورس تلگرام تحت GPL v2+ منتشر شده (فایل `LICENSE` دست‌نخورده است و همهٔ
هدرهای کپی‌رایت فایل‌های موجود حفظ شده‌اند). کد جدید شاد در همین پروژه
با همان مجوز منتشر می‌شود و هنگام توزیع APK، سورس تغییرات باید در دسترس
باشد (همان تعهد GPL که در `XARTELEGRAM.md` هم ذکر شده).
