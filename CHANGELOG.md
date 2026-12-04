# Changelog

## 1.1.0 — 2026-12-05

### Fixed
- **اتصال داخلی (تونل VPN)**: inbound `tun` حالا مطابق اسکیمای رسمی Xray-core است
  (`port: 0` + فقط `mtu`/`name` در settings). فیلدهای ناشناختهٔ sing-box
  (`autoRoute`، `strictRoute`، `endpoint`، `stack`) حذف شدند.
- **سنجش هنگام اتصال**: هستهٔ اندازه‌گیری روی پورت‌های 10818/20818 بالا می‌آید و دیگر
  با پورت‌های تونل (10808/20808) تداخل ندارد.
- پاک‌سازی کامل هسته و TUN بعد از هر خطا و در `onRevoke`.

### Changed
- **تمام پردازنده‌ها**: `abiFilters` حالا `arm64-v8a`، `armeabi-v7a`، `x86`، `x86_64`.
- sniffing: افزودن `quic` به `destOverride`.

### UI
- پالت جدید بنفش شبانه (violet midnight) با هاله‌های aurora.
- دکمهٔ اتصال با گرادیان متناسب با وضعیت (بنفش/نارنجی/قرمز).
- لبهٔ بنفش کارت‌های شیشه‌ای، کاشی‌های آمار جدید.

### Packaging
- APK آماده: `apk/NPV-VPN-1.1.0-universal.apk`
