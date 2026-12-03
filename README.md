# Reminder

اپلیکیشن اندروید مدیریت یادآورها و فروشگاه. کل رابط کاربری یک صفحه‌ی HTML/CSS/JS است که از
داخل `assets` در WebView بارگذاری می‌شود و امکانات سیستمی (اعلان، زمان‌بندی، دانلود و نصب
به‌روزرسانی، درخواست شبکه) از طریق بریج‌های Kotlin در اختیار آن قرار می‌گیرد.

- بسته (applicationId): `com.iborn.reminder`
- نسخه: `3.0.1` (`versionCode` = 15)
- حداقل اندروید: 8 (API 26)، هدف: API 34
- بدون کتابخانه‌ی خارجی؛ فقط WebView سیستمی

## ساختار

| مسیر | توضیح |
| --- | --- |
| `app/src/main/assets/index.html` | تمام رابط کاربری، داده‌های محلی (localStorage) و منطق یادآورها |
| `MainActivity.kt` | میزبان WebView، مجوز اعلان، مسدودکردن ناوبری خارجی |
| `NotificationBridge.kt` | پل JS برای زمان‌بندی اعلان‌ها و وضعیت مجوزها |
| `NotificationScheduler.kt` | همگام‌سازی `AlarmManager` با لیست یادآورها و ذخیره‌ی آن |
| `NotificationReceiver.kt` | نمایش اعلان در زمان موعد و زمان‌بندی مجدد یادآور روزانه |
| `NotificationHelper.kt` | ساخت کانال‌ها و نمایش اعلان |
| `BootReceiver.kt` | بازسازی زمان‌بندی پس از ری‌استارت یا به‌روزرسانی برنامه |
| `StoreBridge.kt` | درخواست‌های HTTPS به API فروشگاه (فقط https) |
| `UpdateBridge.kt` | بررسی GitHub Releases، دانلود APK و بررسی SHA-256 قبل از نصب |

## ساخت

### Codemagic (روش اصلی)

فایل `codemagic.yaml` یک workflow با نام `android-apk` دارد که APK امضاشده می‌سازد.
متغیرهای زیر را در Environment variables کدمجیک (به‌صورت secret) تنظیم کنید:

| متغیر | توضیح |
| --- | --- |
| `REMINDER_KEYSTORE_BASE64` | base64 فایل `.jks` |
| `REMINDER_STORE_PASSWORD` | رمز keystore |
| `REMINDER_KEY_ALIAS` | نام کلید |
| `REMINDER_KEY_PASSWORD` | رمز کلید |
| `REMINDER_VERSION_CODE` | اختیاری، باید از نسخه نصب‌شده بزرگ‌تر باشد |
| `REMINDER_VERSION_NAME` | اختیاری |

اگر این متغیرها کامل نباشند، بیلد به‌صورت debug امضا می‌شود و روی نسخه‌ی منتشرشده نصب
نمی‌شود. برای به‌روزرسانی خودکار درون برنامه، باید همان کلیدی که APKهای قبلی با آن امضا
شده‌اند استفاده شود.

### محلی

```bash
cp keystore.properties.example keystore.properties   # سپس مقادیر را پر کنید
./gradlew assembleRelease        # یا: ./gradlew assembleDebug
```

`keystore.properties` و فایل `.jks` نباید کامیت شوند (در `.gitignore` هستند).

## وضعیت و کارهای باقی‌مانده

- همگام‌سازی فروشگاه (`storeMerge` در `index.html`) ادغام می‌کند: رکوردهایی که
  آفلاین ثبت شده و به سرور نرسیده‌اند پاک نمی‌شوند و فیلدهای `brand` و `product_type`
  محصولات بعد از هر sync از بین نمی‌روند. برند و نوع کالا در `POST/PATCH /products`
  هم به سرور ارسال می‌شوند (سرور از نسخه 3.0.2 پشتیبانی می‌کند).
- توکن دسترسی از «فروشگاه ← وضعیت فروشگاه ← سرور و توکن» ذخیره و به‌صورت
  `Authorization: Bearer` ارسال می‌شود. سرور (PythonAnywhere) اگر متغیر
  `REMINDER_API_TOKENS` را در WSGI تنظیم کند، توکن را اعتبارسنجی می‌کند و توکن
  اشتباه با خطای `unauthorized` (با پیام فارسی در اپ) رد می‌شود؛ بدون این متغیر
  API همچنان بدون احراز هویت باز است.
- `UpdateBridge` ریلیزهای مخزن `ibornco/reminder3.0` را بررسی می‌کند، نه این مخزن.
- فایل‌های `docs/intro-video/` (ویدیوی نمونه و توضیح آن) فعلاً توسط هیچ کدی خوانده نمی‌شوند.
- مجوزها: `ICONS_LICENSE.md` و `app/src/main/assets/lucide-license.txt` مربوط به آیکون‌های
  Lucide (ISC) هستند.
