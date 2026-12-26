# رفع باگ اتصال، چرخش سرور و وضعیت «Connecting» (ریشه‌یابی)

تاریخ: ۲۶ دسامبر ۲۰۲۶ · شاخه: `arena/ddc3795e-xartelegram`

## ۱. چهار ریشهٔ واقعی (همه با کد اثبات‌شده، نه حدس)

| # | ریشه | شاهد در کد | اثر روی کاربر |
|---|---|---|---|
| C1 | Discovery با متد اشتباه اجرا می‌شد | `ShadTransport.discoverHosts()` با `GET` به `shgetdcmess.iranlms.ir` می‌زد؛ پروتکل واقعی `POST` + پاکت `{"api_version":"4","method":"getDCs","data":{},"client":{…}}` است | پاسخ قابل‌استفاده نمی‌آمد → فهرست کشف‌شده تقریباً همیشه خالی → سقوط به لیست ثابت |
| C2 | سه لیست هاست موازی | `ShadConfig.DEFAULT_HOSTS` (۶ هاست ثابت) + `ShadTransport.discoveredHosts` + `session.messengerHost` | هر درخواست از «اولین» کاندید شروع می‌شد، نه ازهاست سالم شناخته‌شده → هر تماس یک timeout کامل |
| C3 | نبود Stickiness / Cooldown | در `ShadClient.postWithFailover` و `ShadTransport.request` حلقه همیشه از ابتدای لیست شروع می‌شد؛ هاست خراب نشانه‌گذاری نمی‌شد | «چرخش بی‌دلیل بین سرورها» و کندی شدید؛ پیام `Cannot reach Shad servers… will automatically rotate` |
| C4 | نشانگر وضعیت از MTProto می‌آمد | `ConnectionsManager.getConnectionState()` مقدار بومی MTProto را برمی‌گرداند؛ در این بیلد MTProto عمداً بسته است (گارد) | UI برای همیشه «Connecting» می‌ماند، حتی وقتی شاد سالم است |

## ۲. اصلاحات این کامیت

| فایل | تغییر |
|---|---|
| `shadservice/transport/HostRegistry.java` (**جدید**) | منبع واحد هاست: اولویت = هاست پین‌شده/آخرین سالم → نتیجهٔ واقعی Discovery → لیست ثابت فقط به‌عنوان آخرین راه. هاست ناموفق ۵ دقیقه Cooldown می‌شود (پایان هزینهٔ timeout تکراری)، و `pin()` بعد از اولین پاسخ واقعی چرخش را متوقف می‌کند |
| `ShadTransport` | Discovery واقعی با `POST getDCs` (نسخه `4`) + پارس `default_api_urls`، و ثبت `default_sockets`/`storages` برای فازهای بعد؛ `candidateHosts()` از رجیستری می‌آید؛ هر موفقیت `pin` و هر شکست شبکه `markFailed` |
| `ShadClient` (مسیر زمان اجرا) | `candidateHosts(session)` از رجیستری با `session.messengerHost` به‌عنوان اولویت اول؛ `ensureDiscovery()` خودکار وقتی کش کهنه است؛ `pin`/`markFailed` در همان نقطه‌های موفقیت/شکست |
| `ShadServiceConfig` | `DISCOVERY_API_VERSION="4"`، `DISCOVERY_METHOD="getDCs"`، لیست ثابت به هاست‌های مستندشده و «آخرین راه» تغییر کرد |
| `ShadUpdates` | شکست موقت شبکه/سرور دیگر حساب را `ERROR` نمی‌کند؛ `CONNECTING` می‌شود (Reconnect). فقط `INVALID_AUTH` واقعی `ERROR` + توقف است. یعنی قطعی موقت، «حساب مرده» و درخواست ورود مجدد تولید نمی‌کند |
| `ConnectionsManager.getConnectionState()` | وقتی حساب شاد وجود دارد، وضعیت از **شاد** می‌آید: هر حساب `CONNECTED` → `Connected`، وگرنه `Connecting`. اگر هیچ حساب شادی نباشد، رفتار استوک (صفحهٔ ورود) دست‌نخورده می‌ماند |

هیچ اعتبارسنجی، امضا یا رمزنگاری شل نشد؛ هیچ لیست ثابتی به‌عنوان مسیر اصلی استفاده نمی‌شود.

## ۳. آنچه هنوز انجام نشده (شفاف)

1. **WebSocket شاد** (`wss://shsocket*.iranlms.ir`): آدرس‌ها الان از Discovery ثبت می‌شوند، اما کلاینت WS و handShake پیاده‌سازی نشده؛ مسیر فعلی Update همان polling state-based است.
2. **نشانگر ۹ حالته** (Disconnected / Checking / Discovering / ConnectingToApi / Connected / Reconnecting / AuthRequired / ServerUnavailable / ProtocolError) و صفحهٔ «شبکهٔ شاد» در تنظیمات (نمایش API/WS/Storage/آخرین sync بدون افشای توکن) هنوز ساخته نشده؛ الان فقط Connected/Connecting از دادهٔ واقعی می‌آید.
3. **جایگزینی صفحهٔ Proxy تلگرام** با وضعیت شاد: هنوز همان صفحهٔ استوک است (بدون هیچ کاربرد MTProto در این بیلد).
4. تست زندهٔ ایران: از این سندباکس ممکن نیست (هر میزبان شاد `000` می‌دهد)؛ باید روی دستگاه بررسی شود.

## ۴. تست‌های لازم روی دستگاه (طبق سناریوهای دستور)

1. اینترنت فعال + API شاد در دسترس → بدون تغییر سرور، وضعیت Connected.
2. DNS شاد ناموفق → خطای شبکهٔ شفاف (نه «rotate»).
3. API فعال، WS قطع → وضعیت نباید Disconnected شود.
4. Storage قطع، API فعال → چت‌ها باید کار کنند.
5. قطع کامل اینترنت → Reconnecting/CONNECTING، بدون Logout.
6. بازگشت اینترنت → بدون دخالت کاربر، Sync جبران شود.
7. تعویض Wi-Fi ↔ داده همراه.
8. هاست اول ناموفق → هاست از Discovery جایگزین شود و همان پین بماند.
