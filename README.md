# NPV VPN — بخش «NPV» پروژه mlmvpn، به‌صورت یک اپ مستقل

این ریپو **بخش «NPV»** از [mmlmvpn_android](https://github.com/kmdnne3-lang/mlmvpn_android) است که کامل استخراج شده و به‌همراه **موتور خودش** یک اپلیکیشن مستقل اندروید ساخته است — نمایشی نیست؛ همهٔ بخش‌ها واقعاً کار می‌کنند:

- **کتابخانهٔ کانفیگ‌ها** ([NpvLibrary](app/src/main/java/com/mlmvpn/lite/npv/NpvLibrary.kt)): وارد کردن لینک‌های vless / vmess / trojan / ss، فایل‌های `.npvt` و `.npvs` (نگه داشته می‌شوند و در خود NPV Tunnel باز می‌شوند؛ رمزگشایی نمی‌شوند)، دو قفسهٔ «صفحهٔ اصلی» و «انبار»، جابه‌جایی و حذف.
- **موتور اتصال** ([XrayEngine](app/src/main/java/com/mlmvpn/lite/XrayEngine.kt) + [LiteVpnService](app/src/main/java/com/mlmvpn/lite/LiteVpnService.kt)): همان Xray core با `libv2ray.aar`، همان inbound تایپ `tun` روی فایل‌دیسکریپتور TUN، همان روتینگ ایران (geosite/geoip) و DNS — عین wiring پروژهٔ اصلی.
- **سنجش واقعی** ([NpvEngine.measure](app/src/main/java/com/mlmvpn/lite/npv/NpvEngine.kt)): برای هر کانفیگ اول یک knock روی پورت، بعد یک درخواست واقعی از طریق خود core؛ نام سرورها با DoH resolve و روی IP پین می‌شود؛ نتیجه مرتب‌سازی «سریع‌ترین اول».
- **بررسی کانفیگ‌های تازه**: خواندن کانال‌های تلگرام از `t.me/s/...` (۴ مرحلهٔ شماره‌دار با نمایش پیشرفت)، لینک‌های اشتراک داخل پست‌ها، و ۲۵+ فهرست عمومی گیت‌هابی؛ پرسش قبل از خاموش‌کردن تونل و قبل از آزمودن و حذف خراب‌ها.
- **منابع پیش‌فرض**: `assets/npv/seed.txt` (کانفیگ‌های همراه برنامه) و `assets/npv/channels.txt` (۱۰۰ کانال پیش‌فرض).
- **باز کردن با NPV** ([NpvImportActivity](app/src/main/java/com/mlmvpn/lite/ui/npv/NpvImportActivity.kt)): فایل `.npvt`/`.npvs` یا متن اشتراکی از تلگرام/فایل‌منیجر مستقیم به کتابخانه می‌آید.

## تغییرات نسخهٔ 1.2.0

- **آماری جدا برای آپلود و دانلود**: ترافیک از شمارنده‌های خود هستهٔ Xray به‌صورت `uplink`/`downlink` خوانده می‌شود و صفحهٔ اصلی چهار کاشی دارد: «آپلود»، «دانلود»، «مجموع آپلود»، «مجموع دانلود» — بخش آپلود/دانلود دیگر خالی نمی‌ماند.
- **علامت کانفیگ انتخاب‌شده درست شد**: کانفیگی که وصل است همیشه علامت می‌خورد، حتی بعد از ری‌استارت برنامه یا وقتی سرویس خودش تونل را برپا کرده (نگاشت `npv:<hash>` به ردیف کتابخانه با رشتهٔ هش).
- **«درباره»**: لینک پروژه در گیت‌هاب و لینک حمایت مالی (https://donito.me/Amibipoor) داخل خود برنامه.
- APK به‌روز: `apk/NPV-VPN-1.2.0-universal.apk`

## تغییرات نسخهٔ 1.1.0

- **رفع مشکل اتصال داخلی**: کانفیگ inbound `tun` حالا دقیقاً مطابق اسکیمای رسمی Xray-core (پروژهٔ `proxy/tun/README.md`) ساخته می‌شود — فیلد `port: 0` اضافه شد و فیلدهای ناشناختهٔ سبک sing-box (`autoRoute`، `strictRoute`، `endpoint`، `stack`) که هستهٔ Xray آن‌ها را نمی‌شناسد حذف شدند. هسته روی اندروید fd تونل را از متغیر محیطی `xray.tun.fd` می‌خواند که `startLoop` ست می‌کند.
- **رفع تداخل پورت سنجش**: هستهٔ آزمایشی «سنجش» حالا روی پورت‌های مجزا (10818/20818) بالا می‌آید، پس وقتی تونل وصل است هم سنجش کار می‌کند.
- **پشتیبانی از تمام پردازنده‌ها**: APK شامل هر ۴ معماری است — `arm64-v8a`، `armeabi-v7a`، `x86`، `x86_64` (فایل `apk/NPV-VPN-1.1.0-universal.apk`).
- **گرافیک جدید**: پس‌زمینهٔ بنفشِ شبانه با دو هالهٔ نوری (violet + cyan)، دکمهٔ اتصال با گرادیان رنگی متناسب با وضعیت، کارت‌های شیشه‌ای با لبهٔ بنفش و کاشی‌های آمار جدید.
- پاک‌سازی کامل در خطا (`teardown` بعد از fail) و مدیریت `onRevoke` (وقتی VPN دیگری جایش را می‌گیرد).
- sniffing شامل `quic` شد برای پوشش بهتر ترافیک.

## صفحهٔ برنامه

- کارت شیشه‌ای وضعیت با دکمهٔ اتصال (سریع‌ترین کانفیگ سالم)، تایمر، سرعت و کل ترافیک
- «منبع کانفیگ‌ها»: کانال‌های خودتان + پیش‌فرض‌ها، دریافت تازه‌ها، و «انبار» با علامت‌زدن سالم‌ها و فرستادن به صفحهٔ اصلی
- «سنجش» برای هر دو قفسه، حذف خراب‌ها، انتقال و حذف گروهی
- UI با کامپوننت‌های iOS-Like (گروه‌های inset، اکشن‌شیت، IosScreen) و فارسی/انگلیسی بر اساس زبان گوشی

## بیلد

```bash
bash scripts/prepare-libs.sh        # libv2ray.aar + geoip.dat/geosite.dat از منابع عمومی
./gradlew :app:testReleaseUnitTest :app:assembleRelease
```

خروجی: `app/build/outputs/apk/release/app-release.apk` (در بیلد CI با `-PmlmTestSign` دیباگ‌ساین می‌شود). یک APK آمادهٔ نصب با هر ۴ معماری در [apk/NPV-VPN-1.2.0-universal.apk](apk/NPV-VPN-1.2.0-universal.apk) نگه داشته می‌شود.

CI: [.github/workflows/android.yml](.github/workflows/android.yml) — روی هر push به `main`، APK را می‌سازد و به‌عنوان artifact آپلود می‌کند. فایل‌های موتور (libv2ray.aar و geo) در گیت نیستند و توسط `scripts/prepare-libs.sh` از منابع عمومی گرفته می‌شوند.

## ساختار

```
app/src/main/java/com/mlmvpn/lite/
  XrayEngine.kt / XrayConfig.kt / LiteVpnService.kt   ← موتور Xray + سرویس VPN
  ConfigParser.kt / LinkUri.kt / ProfileStore.kt      ← پارس لینک‌ها و ذخیرهٔ پروفایل‌ها
  MainActivity.kt                                     ← ریشهٔ برنامه: صفحهٔ NPV
  npv/VpnConfig.kt / NpvLibrary.kt / NpvEngine.kt     ← کتابخانه، سنجش، منبع‌ها و refresh
  ui/NpvUi.kt                                         ← کامپوننت‌های UI (شیشه، IosScreen و…)
  ui/npv/NpvScreen.kt / NpvSourcesPage.kt / NpvImportActivity.kt
app/src/test/java/com/mlmvpn/lite/                    ← ۱۳ تست JVM پارسر و کانفیگ
```

## نکته‌ها

- پروندهٔ موتور `libv2ray.aar` از [2dust/AndroidLibXrayLite](https://github.com/2dust/AndroidLibXrayLite/releases) و فایل‌های geo از [Loyalsoldier/v2ray-rules-dat](https://github.com/Loyalsoldier/v2ray-rules-dat/releases) و [v2fly/geoip](https://github.com/v2fly/geoip/releases) گرفته می‌شوند.
- کانفیگ‌های رایگان (کانال‌ها و فهرست‌های عمومی) مال دیگران هستند؛ برای کارهای حساس فقط به کانفیگ خودتان یا HTTPS اعتماد کنید.
- این برنامه وابستگی رسمی به NPV Tunnel ندارد؛ فایل‌های `.npvt`/`.npvs` فقط نگه داشته و در همان برنامه باز می‌شوند.
- مجوز: GPLv3 (به ارث از پروژهٔ اصلی).
