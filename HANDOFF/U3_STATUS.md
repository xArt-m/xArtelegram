# U3 — اتصال Inbox مشترک به رابط کاربری: وضعیت و تغییر این نوبت

تاریخ: ۲۶ دسامبر ۲۰۲۶ · شاخه: `arena/ddc3795e-xartelegram` · بیلد مرجع: `a2bff91` (merge) + تغییر U3 این نوبت

## ۱. واقعیت کد (بازرسی، نه ادعا)

`KNOWN_ISSUES.md` قدیمی می‌گفت «لیست گفتگو هنوز از مسیر دادهٔ تلگرام رندر می‌شود». این جمله **کهنه** بود. بازرسی کد merge‌شده نشان می‌دهد اتصال انجام شده است:

| قطعه | مسیر | نقش واقعی |
|---|---|---|
| `ShadUnifiedAdapter` (۱۲۸۳ خط) | `messenger/xart/ShadUnifiedAdapter.java` | برای هر گفتگوی هر حساب یک «گفتگوی مصنوعی» با `dialogId` اختصاصی می‌سازد، در `MessagesController` ثبت می‌کند، تاریخچه را پر می‌کند و لیست را reload می‌کند |
| ارسال | `SendMessagesHelper` (۴ نقطه) + `handleSend` | اگر گفتگو شادی باشد، ارسال روی همان حساب مالک انجام می‌شود |
| ویرایش/حذف/فوروارد/ری‌اکشن | `handleEdit` / `handleDelete` / `handleForward` / `handleReaction` | RPC واقعی شاد روی حساب مالک |
| تایپینگ | `MessagesController.sendTyping` → `handleTyping` | `sendChatActivity` شاد (throttle شده) |
| Seed اولیه | `LaunchActivity:579` و `LoginActivity:1683` → `seedAllAsync()` | همهٔ حساب‌ها، جدا و بدون توقف یکی به‌خاطر دیگری |
| Updateها | `shad/ShadUpdates.java` | هر حساب یک حلقهٔ state-based polling مستقل (۱٫۵s تا ۳۰s با backoff)، dedup و جبران updateهای ازدست‌رفته |

نتیجه: **Inbox مشترک به UI متصل است**، اما دو کمبود محصولی داشت:

1. هیچ نشانه‌ای نمی‌گفت هر گفتگو مال کدام حساب است.
2. فیلتر بر اساس حساب وجود نداشت.

## ۲. تغییری که این نوبت اعمال شد

فقط مورد (۱) — با حداقل سطح تماس و بدون دست‌زدن به `DialogCell` (فایل ۶۶۲۲ خطی، پرریسک برای ویرایش بدون کامپایلر محلی):

- `ShadUnifiedAdapter.accountBadge(dialogId)` — برچسب کوتاه حساب مالک از **دادهٔ واقعی نشست** (۴ رقم آخر شمارهٔ همان حساب؛ اگر شماره نبود، `ShadAccount.getLabel()`)، و **فقط وقتی بیش از یک حساب متصل است**. با یک حساب، ظاهر کاملاً بدون تغییر می‌ماند.
- `withAccountBadge(name, badge)` — الحاق « · …9225» به نام نمایشی، بدون دست‌زدن به خود نام.
- اعمال در `buildPeerUser` (روی `last_name`) و `buildPeerChat` (روی `title`) — یعنی هم در لیست گفتگوها و هم در سربرگ چت دیده می‌شود.

هیچ داده‌ای جعل نشد؛ هیچ مسیر شبکه‌ای اضافه نشد؛ هیچ fallback تلگرامی اضافه نشد. با کمتر از دو حساب، برچسب `null` است و رفتار دقیقاً استوک می‌ماند.

## ۳. کمبودهای باقی‌ماندهٔ U3 (شفاف)

| # | مورد | وضعیت | کار لازم |
|---|---|---|---|
| U3-a | نمایش حساب مالک در لیست | ✅ انجام شد (این نوبت) | تأیید روی دستگاه |
| U3-b | فیلتر/تب بر اساس حساب | ❌ باقی | بهترین گزینه: استفاده از infra «پوشه‌های» تلگرام (DialogFilter) و ساخت یک پوشه به‌ازای هر حساب شاد + پوشهٔ «همه»؛ نیازمند اتصال به `MessagesController.dialogFilters` |
| U3-c | بَج اختصاصی داخل سلول (نه پسوند نام) | ❌ باقی | تغییر `DialogCell` (پرریسک؛ بعد از سبز شدن بیلد و با یک CI cycle مستقل) |
| U3-d | تأیید زنده روی دستگاه | ❌ | فقط با تو: نصب APK و فرستادن لاگ |

## ۴. ریسک و برنامهٔ تأیید

- تغییر فقط داخل `ShadUnifiedAdapter` است و از APIهای موجود استفاده می‌کند (`ShadAccountManager.get/size/getLabel`, `ShadAccount.session`). بدون import جدید.
- کامپایلر مرجع: GitHub Actions روی همین شاخه (بخش گزارش نهایی).
- اگر بیلد قرمز شد، تنها فایل قابل‌برگشت همین است: `git revert` کامیت U3 کافی است و بقیهٔ merge دست‌نخورده می‌ماند.

---

## ۵. بیلد: اولین مانع واقعی (و رفع آن)

اجرای CI روی همان merge (`a2bff91`, run `51954243851`) **قرمز شد**. خطاها از کد ارثی Phase 4c بودند، نه از این شاخه:

```
> Task :TMessagesProj:compileDebugJavaWithJavac FAILED
ShadTransport.java:188..201: error: unreported exception JSONException / Exception;
        must be caught or declared to be thrown     (۱۰ مورد)
```

علت: متد `ShadTransport.request()` بدنهٔ `try` را فقط با `catch (ShadException)` بسته بود، در حالی که `new JSONObject()`/`put()` (که `JSONException` می‌اندازند) و `WireCrypto.aesEncrypt/rsaSignSha256` (که `Exception` می‌اندازند) داخل آن بودند. متد خواهرِ `handshakeRequest()` این catch را داشت — یعنی اشکال موضعی و ساده بود.

رفع (کامیت `29eb468`): افزودن `catch (Exception e)` که خطاهای محلی JSON/رمزنگاری را به `ShadException.protocol` تبدیل می‌کند. عمداً **نه** چرخش هاست و **نه** موفقیت ساختگی: خطای پروتکل باید صریح گزارش شود.

بازرسی اضافی برای اطمینان از نبودِ خطاهای مشابه:
- اسکنر try/catch روی سه بستهٔ `shadservice`، `shad`، `xart`: تنها یک مورد مشکوک (`ShadUpdates.run`) که در بازرسی دستی `catch (Exception)` داشت → منفی کاذب.
- بررسی همهٔ `import org.telegram...` در این سه بسته: همه resolve می‌شوند (۰ مورد گمشده).

بیلد جدید: run `51958841342` روی `29eb468` — در لحظهٔ نگارش این سند در حال اجرا (مرحلهٔ `Build debug APK`؛ بیلد native تلگرام حدود یک ساعت طول می‌کشد). **نتیجهٔ آن هنوز اعلام نشده و موفق فرض نمی‌شود.**
