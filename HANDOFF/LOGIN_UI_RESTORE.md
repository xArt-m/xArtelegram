# بازگرداندن صفحه ورود اصلی تلگرام (ریشه‌یابی + اصلاح)

تاریخ: ۲۶ دسامبر ۲۰۲۶ · کامیت مبنا: `adb6507` · این تغییر: کامیت بعدی روی همین شاخه

## ۱. مشکل (بازتولید)

اسکرین‌شات/کد نشان می‌دهد که ورودی برنامه در نسخهٔ فعلی به `ShadLoginFragment` می‌رفت: یک صفحهٔ دست‌ساز با `LinearLayout + EditText + Button` (فایل `shadservice/ui/ShadLoginFragment.java`، ۳۱۲ خط). این همان چیزی است که نباید باشد: صفحهٔ ورود سلایق‌محور، نه صفحهٔ ورود تلگرام.

## ۲. ریشه (با Git اثبات‌شده)

| کامیت | کاری که کرد | اثر |
|---|---|---|
| `a61d2b4` (v1.07) | `LoginActivity` اصلی تلگرام را با یک state machine شاد (Phone → Password → Code) درون همان UI وصل کرد | ✅ همان الگوی درست |
| `a0f332d` (Phase 4b) | در `LaunchActivity.getClientNotActivatedFragment()` عبارت `return new LoginActivity();` را با `return new ShadLoginFragment();` عوض کرد (کامنت قبلی خودش می‌گفت: «the ORIGINAL Telegram login UI, driven by the Shad backend») | ❌ UI اصلی کنار گذاشته شد |
| `2ccee25` (Phase 4c) | ۹ نقطهٔ UI دیگر (Intro ×۲، Logout، MainTabs ×۲، Profile، UserInfo، XArtAccounts، ExternalAction) را هم از `LoginActivity` به `ShadLoginFragment` تغییر داد | ❌ گسترش انحراف |

نتیجه: هم مسیر درست (LoginActivity با بک‌اند شاد) موجود بود، هم مسیر غلط ساخته شد. کد درست حذف نشده بود؛ فقط از مسیر خارج شده بود.

## ۳. اصلاح این کامیت (فقط همان نقاط، بدون بازنویسی UI)

۹ نقطه به `LoginActivity` (صفحهٔ ورود اصلی تلگرام) برگشت. هیچ‌کدام از فایل‌های UI بازطراحی نشدند؛ فقط شیء صفحهٔ ورود عوض شد:

| فایل | تغییر |
|---|---|
| `LaunchActivity` | `getClientNotActivatedFragment()` → `return new LoginActivity();` (ورودی اصلی برنامه) |
| `IntroActivity` ×۲ | `new LoginActivity().setIntroView(frameContainerView, startMessagingButton)` |
| `LogoutActivity` | `new LoginActivity(availableAccount)` |
| `MainTabsActivity` ×۲ | `new LoginActivity()` / `new LoginActivity(availableAccount)` |
| `ProfileActivity` | `f.presentFragment(new LoginActivity(freeAccount))` |
| `UserInfoActivity` | `new LoginActivity(availableAccount)` |
| `XArtAccountsActivity` | `new LoginActivity()` (افزودن حساب) |
| `ExternalActionActivity` | `new LoginActivity()` |

`ShadLoginFragment.java` فعلاً **حذف نشد** (کد مرده است و در مسیر اجرا نیست) تا تغییر این مرحله کوچک و قابل بازگشت بماند؛ حذف آن یک مرحلهٔ جداگانه و بی‌خطر است.

## ۴. یک مسیر تلگرام پنهان که همزمان بسته شد

`ConnectionsManager.sendRequestInternal` گاردی داشت که فقط وقتی «حداقل یک حساب شاد وجود دارد» MTProto را می‌بست. یعنی **در نصب تازه** (هنوز هیچ حساب شادی نیست) صفحهٔ ورود می‌توانست درخواست واقعی MTProto به تلگرام بفرستد — نقض مستقیم «هیچ درخواستی به تلگرام».

اصلاح: گارد بی‌قید و شرط شد (`SHAD_SHELL_NO_MTPROTO` برای حساب شل ۰). هیچ اعتبارسنجی یا امنیتی شل نشد؛ فقط مسیر شبکهٔ تلگرام بسته شد.

## ۵. آنچه عمداً تغییر داده نشد (و چرا)

پنج نقطهٔ باقی‌مانده که به `ShadLoginFragment` اشاره می‌کنند، همه مربوط به قابلیت‌های **مخصوص حساب تلگرام** هستند و روی مسیر اجرای اولیه نیستند:
`BillingController` (Stars)، `ActionIntroActivity` (تغییر شماره)، `DialogsActivity` (پیشنهاد ایمیل)، `LaunchActivity.openEmailSettings`، `PrivacySettingsActivity` (تغییر ایمیل).

این‌ها در گام بعد باید «غیرفعال با پیام روشن» شوند، نه اینکه صفحهٔ ورود شاد را باز کنند. تغییرشان در این کامیت انجام نشد تا سطح تغییر کوچک بماند؛ در `KNOWN_ISSUES.md` ثبت شد.

## ۶. برنامهٔ تأیید (روی دستگاه، توسط مالک)

1. نصب APK روی دستگاه با شبکهٔ ایران، بدون هیچ حساب قبلی (Clear data).
2. اسکرین‌شات صفحهٔ ورود: باید ظاهر اصلی تلگرام باشد (لوگو/نام X.Art Shad) و ورودی شماره.
3. واردکردن شمارهٔ واقعی شاد → کد SMS → ورود.
4. اگر مرحلهٔ اضافه‌ای آمد، فقط اگر سرور شاد واقعاً آن را خواسته باشد.
5. بستن و بازکردن برنامه: نباید دوباره کد بخواهد.
6. `adb logcat | grep -i "xA Sh"` نباید هیچ درخواست MTProto یا مقصد تلگرام نشان دهد.
