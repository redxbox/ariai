# اسکن کامل پروژه با CodeScene و دریافت گزارش در GitHub

workflow دستی **`CodeScene Full Scan`** یک **Full Analysis** از پروژهٔ CodeScene اجرا می‌کند و نتیجه را به‌صورت Artifact در همان اجرای GitHub Actions ذخیره می‌کند. این روش Delta Analysis یا اسکن فقط تغییرات PR نیست.

> **هشدار مهم: این ریپازیتوری public است.** Artifact گزارش می‌تواند برای خوانندگان ریپو قابل‌دسترس باشد و دادهٔ کامل ممکن است شامل نام نویسندگان، issueهای متصل، مسیرهای داخلی سرور و اطلاعات سازمانی باشد. پیش از اجرای workflow این موارد را بررسی و انتشار را صریحاً تأیید کن. خود workflow هیچ گزارش را خودکار اجرا یا منتشر نمی‌کند.

## خروجی چه چیزی را شامل می‌شود؟

Artifact با نام `codescene-full-scan` شامل موارد زیر است:

- `report.md`: خلاصهٔ خواندنی، معیارها، زبان‌ها، فایل‌های با Code Health پایین و تخلفات قواعد.
- `analysis.json`: جزئیات کامل تحلیل با شناسهٔ دقیق.
- `files.json`: **همهٔ صفحات فایل‌ها** با همهٔ فیلدهای برگردانده‌شده، از جمله Code Health، hotspot، defects، recommendations و rule violations در صورت وجود.
- `components.json` و پوشهٔ `components/`: مؤلفه‌ها، جزئیات هر مؤلفه، فایل‌های آن و تجربهٔ زبانی در صورت پشتیبانی API.
- `commits.json` و `issues.json`: همهٔ صفحات commitها و issueها.
- آمار نویسنده و branch، فعالیت commit، technical debt، تجربهٔ زبانی، repositoryها، قواعد Code Health و نسخهٔ CodeScene در صورت پشتیبانی.
- `export-manifest.json`: تعداد رکوردها، لیست endpointهای ناموفق، وضعیت صفحه‌بندی هر خروجی، فهرست خروجی‌های ناقص، حجم و SHA-256 هر فایل.
- `polling-status.json` و `project-status.json`: وضعیت اجرای تحلیل.
- `scope-preflight.json`: نتیجهٔ بررسی فعال بودن Full Scan Code Health پیش از شروع کار.

اگر حتی یک endpoint درخواست‌شده در دسترس نباشد، `api_export_complete` در manifest برابر `false` می‌شود و endpointهای ازدست‌رفته صریحاً لیست می‌شوند. هر دو خروجی `technical-debt` نیز با کلید `result` صفحه‌بندی می‌شوند و پارامتر `refactoring_targets=true` در همهٔ صفحات حفظ می‌شود. بخش `pagination` در manifest برای هر خروجی `exported_page_count`، `max_pages`، `record_count` و `complete` را ثبت می‌کند؛ اگر صفحه‌ای دریافت نشود، خروجی در `incomplete_exports` قرار می‌گیرد و `api_export_complete` برابر `false` می‌شود. بنابراین گزارش ناقص به‌اشتباه کامل معرفی نمی‌شود.

**محدودیت:** این Artifact همهٔ دادهٔ قابل‌دسترس از REST API نسخهٔ 2 را جمع می‌کند؛ لزوماً همهٔ اطلاعات داخلی دیسک CodeScene یا جزئیات UI-only را ندارد. تنظیمات پروژه و credentialهای PM integration عمداً export نمی‌شوند. Token نیز هرگز در Artifact نوشته نمی‌شود.

## پیش‌نیازها

1. یک پروژه در CodeScene که به ریپازیتوری `redxbox/ariai` متصل باشد.
2. توجه: CodeScene **branch تنظیم‌شده در پروژهٔ خودش** را اسکن می‌کند. این workflow شاخهٔ CodeScene را تغییر نمی‌دهد. برای اسکن شاخهٔ دیگر، باید پروژهٔ CodeScene روی همان branch تنظیم شود.
3. آدرس API باید از runner میزبانی‌شدهٔ GitHub با HTTPS قابل‌دسترس باشد. `localhost` روی کامپیوتر شما برای GitHub Actions قابل‌دسترس نیست.
4. یک Personal Access Token با دسترسی به همین پروژه و مجوز REST خواندن و اجرای تحلیل (`run-analysis`).
5. گزینهٔ **Full Scan Code Health** در پروژهٔ CodeScene فعال باشد (`scan-all-code-in-project: true`). در غیر این صورت ممکن است فقط hotspotها امتیاز بگیرند و میانگین Code Health کل codebase در دسترس نباشد. workflow پیش از اسکن این تنظیم را بررسی می‌کند و در صورت `false` بودن صریح، متوقف می‌شود؛ تنظیم پروژه را مخفیانه تغییر نمی‌دهد.

## تنظیم اولیه در GitHub

در ریپازیتوری برو به:

**Settings → Secrets and variables → Actions**

### Secrets

مقدار زیر را فقط در Secrets وارد کن و در چت یا ریپو قرار نده:

| نام | مقدار |
|---|---|
| `CODESCENE_TOKEN` | Personal Access Token CodeScene |

### Variables

| نام | مقدار نمونه |
|---|---|
| `CODESCENE_API_URL` | Cloud: `https://api.codescene.io/v2` |
| `CODESCENE_API_URL` | On-prem: `https://codescene.example.com/api/v2` |
| `CODESCENE_PROJECT_ID` | شناسهٔ عددی پروژه، مثلاً `123` |

اگر آدرس root سرور را بدهی، اسکریپت برای `api.codescene.io` پیشوند `/v2` و برای سرورهای دیگر `/api/v2` اضافه می‌کند. دادن آدرس کامل versioned نیز پشتیبانی می‌شود. HTTP بدون TLS در CI پذیرفته نمی‌شود تا Token افشا نشود.

شناسهٔ پروژه را می‌توانی از پاسخ این endpoint پیدا کنی:

```text
GET {CODESCENE_API_URL}/projects
```

## اجرای اسکن

بعد از merge شدن workflow به branch پیش‌فرض:

1. برو به **Actions → CodeScene Full Scan → Run workflow**.
2. گزینهٔ `trigger_analysis` را روی `true` بگذار تا اسکن جدید شروع شود.
3. برای export آخرین تحلیل کامل ازقبل‌انجام‌شده، بدون شروع اسکن تازه، آن را روی `false` بگذار.
4. اگر API اجازهٔ خواندن تنظیم پروژه را نداد و خودت از پنل CodeScene مطمئن شده‌ای که **Full Scan Code Health** فعال است، `confirm_full_code_health` را روی `true` بگذار. این تأیید در گزارش با عنوان `user-confirmed` ثبت می‌شود. اگر API صریحاً مقدار `false` را برگرداند، این گزینه آن را نادیده نمی‌گیرد و اجرا متوقف می‌شود.

یا با GitHub CLI:

```bash
gh workflow run codescene-full-scan.yml \
  --repo redxbox/ariai \
  -f trigger_analysis=true
```

workflow حداکثر 60 دقیقه منتظر تحلیل می‌ماند و job سقف 90 دقیقه دارد. قبل از export بررسی می‌کند که هم **شناسهٔ تحلیل تغییر کرده** و هم وضعیت پروژه terminal شده باشد؛ بنابراین تحلیل قدیمی با وضعیت `ok` به‌عنوان نتیجهٔ اسکن جدید پذیرفته نمی‌شود.

## خواندن کامل نتیجه

اجرای workflow را پیدا کن:

```bash
gh run list \
  --repo redxbox/ariai \
  --workflow=codescene-full-scan.yml \
  --limit 5
```

سپس همهٔ فایل‌ها را دانلود کن:

```bash
gh run download RUN_ID \
  --repo redxbox/ariai \
  --name codescene-full-scan \
  --dir /tmp/codescene-full-scan
```

ترتیب پیشنهادی برای بررسی:

```text
/tmp/codescene-full-scan/report.md
/tmp/codescene-full-scan/export-manifest.json
/tmp/codescene-full-scan/analysis.json
/tmp/codescene-full-scan/files.json
```

پیش از پذیرش export به‌عنوان کامل، در `export-manifest.json` بررسی کن که `api_export_complete` و `pagination_complete` هر دو `true` باشند و برای هر خروجی در `pagination` مقدار `exported_page_count` با `max_pages` برابر باشد. این بررسی فقط کامل‌بودن دریافت API را نشان می‌دهد؛ تأیید مستقل Full Scan و exclusionهای پروژه همچنان جداگانه لازم است.

Artifact به‌مدت 30 روز نگه داشته می‌شود. گزارش می‌تواند شامل نام نویسندگان، issueها، مسیر ریپازیتوری‌ها و مسیر داخلی تحلیل CodeScene باشد؛ آن را مثل دادهٔ حساس پروژه مدیریت کن.

## آزمون بدون Token

```bash
python3 -m unittest discover \
  -s .github/scripts/tests \
  -p 'test_codescene_full_scan.py' \
  -v
```

این آزمون‌ها کاملاً offline و با پاسخ‌های mock هستند؛ جایگزین یک اجرای واقعی با Token و پروژهٔ CodeScene نیستند.

## خطاهای رایج

- **HTTP 401 یا 403:** Token نامعتبر است، منقضی شده یا به پروژه/endpoint دسترسی ندارد.
- **HTTP 404 برای پروژه:** `CODESCENE_PROJECT_ID` یا پیشوند API (`/v2` در Cloud و `/api/v2` در on-prem) اشتباه است.
- **Timeout:** تحلیل هنوز تمام نشده، در صف است یا خطای CodeScene دارد؛ `polling-status.json` و لاگ job را بررسی کن.
- **عدم اتصال شبکه:** سرور CodeScene باید از GitHub-hosted runner با HTTPS قابل‌دسترس باشد؛ `localhost` کافی نیست.
- **خطای scope-preflight:** گزینهٔ **Full Scan Code Health** را در CodeScene فعال کن. اگر API تنظیم را expose نمی‌کند، پس از بررسی دستی پنل از `confirm_full_code_health` استفاده کن.
- **`api_export_complete: false`:** فهرست `unavailable_endpoints` و `incomplete_exports` را ببین. ممکن است پلن، نسخهٔ CodeScene یا سطح دسترسی Token برخی endpointها را پشتیبانی نکند، یا دریافت یکی از صفحات یک endpoint ناقص مانده باشد.
