# AriAi Privacy Policy

**Effective date: 5 November 2026**

This policy describes the AriAi Android app ("AriAi"). It applies to the app distributed through Google Play, Cafe Bazaar, Myket, and as a signed APK from the GitHub releases page, and to data handled by the app. The developer is Vahid Mehrabadi, Software Engineer; website: www.ariai.codes; contact: support@ariai.codes. The policy is published at [github.com/redxbox/ariai](https://github.com/redxbox/ariai).

## The short version

AriAi has no AriAi account, developer-operated chat backend, advertising SDK, or analytics service. It includes an optional crash-reporting service (Sentry) that is off by default. Your conversations and files are stored in the app's private storage on your device. When you choose to use an AI provider, search service, speech-recognition service, URL/repository reader, or MCP server, the information needed for that feature is sent to that service. Those services are operated by you or by third parties, and their own privacy terms apply.

## Information handled by AriAi

Depending on the features you use, AriAi handles:

- Chat titles, prompts, conversation history, model responses, agent instructions, and tool results.
- Files you select or create in the app, including images, documents, audio/video, generated media, and workspace files.
- Provider and endpoint settings, model preferences, search settings, and MCP server configuration.
- API keys, MCP authentication values, and any credentials you place in custom provider headers, request bodies, or model-specific headers.
- OAuth access/refresh tokens and temporary sign-in data, including the authorization state and PKCE verifier.
- Speech-recognition text returned by the Android speech-recognition service.

Chats, settings, and files are kept in app-private storage on your device. AriAi does not separately encrypt chat history or file contents. Provider API keys, custom provider headers/request bodies/model headers, search keys, MCP authentication values, OAuth access/refresh-token state, and pending OAuth sign-in data (including the PKCE verifier) are encrypted with an AES key held by Android Keystore before they are saved. Android cloud backup is disabled for the app. Local data remains until you delete it in AriAi, clear the app's storage, or uninstall the app; uninstalling or clearing storage can also remove credentials needed to reconnect your services.

## When information is sent off your device

AriAi does not send your data to an AriAi-operated server. A feature sends data to a service only when you configure or invoke it:

- **AI providers:** When you send a prompt, the selected provider/endpoint receives the conversation context and any selected attachments needed to answer. If the model uses a tool, relevant tool arguments and results can also be included. The provider may process or retain this information under its own terms and settings. For a custom endpoint, the endpoint operator is responsible for its handling. If you configure OAuth 2.0, AriAi exchanges the authorization code at the token endpoint you specify using PKCE, sends the resulting access token in the provider request’s `Authorization` header, and sends refresh requests to that token endpoint when needed. AriAi does not ask for or store an OAuth client secret.
- **Search services:** A web-search query is sent to the search service you select (for example, its configured API). Search results can be passed to the selected AI provider as context. Provider API keys are sent to their configured service for authentication.
- **Voice input and speech output:** AriAi requests microphone access only for voice input. Android's selected speech-recognition service receives audio for transcription and returns text; that service may process audio on-device or remotely under its own policy. AriAi does not intentionally save the raw voice-input recording. Text-to-speech uses the Android speech engine selected on the device.
- **MCP servers:** If you enable MCP for an agent and allow specific tools, AriAi sends the tool arguments to the MCP server you configured and receives its response. The server can process those arguments and may keep its own logs. Static credentials and OAuth access tokens are sent in request headers, not in the URL. For OAuth, authorization-code exchange and token refresh go to the token endpoint you configure. Remote MCP and OAuth endpoints require HTTPS; loopback development endpoints may use local HTTP.
- **URL and public-repository tools:** When you ask AriAi to read a URL, it requests that URL. The optional GitHub repository reader makes read-only requests to GitHub's public API for a repository URL you provide. Retrieved content may then be included in a prompt sent to your selected AI provider.

Internet requests use HTTPS where supported and required by the endpoint. Plain HTTP is blocked except for device-local development endpoints. If you configure a third-party or self-hosted endpoint, review its security and privacy practices before sending information.

## Permissions and device access

The app requests internet access to contact the services you configure and microphone access when you start voice input. Camera permission is requested only when you take a chat photo or open the provider QR scanner; camera frames are processed in the app for the requested capture or QR scan and are not intentionally sent to AriAi-operated servers. Media and document selection uses Android's system pickers, so the app can access only the items you choose. PDF/DOCX text extraction and Persian/English OCR for scanned PDF pages use bundled software on-device (up to 20 OCR pages per PDF); no OCR service receives the document. Extracted text is sent to the selected AI provider only when you send the message. AriAi does not request contacts, location, or advertising-ID permissions.

## Sharing, advertising, and diagnostics

AriAi contains no ads and no analytics SDK. Crash reporting uses Sentry and is off by default; it only sends data after you turn on "Send crash reports" in Preferences. When it is on, crash details such as the error stack, app version, Android version, and device model are sent to Sentry, and personal-data collection is disabled in the SDK. Chat text and files are not sent on purpose, but an error message can contain text, so turn it off if that concerns you. The app does not sell personal information. Data is shared with the external service you choose only as needed to provide the feature you invoked; those services act under their own terms, not this policy. Android and the service providers may have their own system-level logging or diagnostic practices.

## Your choices and deletion

You can choose which provider, search service, MCP server, and agent tools to use; avoid sending sensitive information; remove saved credentials and configurations in the app; delete chats and generated files; revoke microphone permission in Android settings; or stop using a third-party service. To remove all app-local data, clear AriAi's storage or uninstall it. Deletion in AriAi cannot remove information already received or retained by a provider, speech service, search service, GitHub, or MCP server; contact that service directly for its deletion controls.

## Children

AriAi is a general-purpose tool and is not designed to collect information from children. Parents or guardians should supervise children's use of AI services and MCP tools.

## Changes and contact

This policy may be updated when app behavior changes. The current version is published at the repository link above. For privacy questions or requests, email support@ariai.codes. You can also use the [AriAi GitHub issue tracker](https://github.com/redxbox/ariai/issues). GitHub issues are public: do not include prompts, API keys, authentication values, personal information, or other confidential data in an issue.

---

# سیاست حریم خصوصی AriAi

**تاریخ اجرا: ۲ نوامبر ۲۰۲۶**

این سیاست دربارهٔ برنامهٔ اندرویدی AriAi است و نحوهٔ پردازش داده‌ها توسط برنامه را توضیح می‌دهد. نسخهٔ جاری در [مخزن عمومی AriAi در GitHub](https://github.com/redxbox/ariai) منتشر می‌شود.

## خلاصه

AriAi حساب کاربری، سرور گفتگو که توسط توسعه‌دهنده اداره شود، تبلیغات، ابزار تحلیل رفتار یا سرویس گزارش خرابی ندارد. گفتگوها و فایل‌ها در فضای خصوصی برنامه روی دستگاه شما نگهداری می‌شوند. وقتی از ارائه‌دهندهٔ هوش مصنوعی، جستجو، تشخیص گفتار، خواندن نشانی/مخزن یا سرور MCP استفاده می‌کنید، اطلاعات لازم برای آن قابلیت به همان سرویس ارسال می‌شود. آن سرویس‌ها را شما یا اشخاص ثالث اداره می‌کنند و سیاست‌های خودشان بر پردازش دادهٔ دریافتی حاکم است.

## اطلاعاتی که AriAi پردازش می‌کند

بسته به قابلیت‌های استفاده‌شده، برنامه می‌تواند عنوان و محتوای گفتگو، پاسخ مدل، دستورهای Agent، نتیجهٔ ابزار، فایل‌های انتخابی یا ساخته‌شده، تنظیمات ارائه‌دهنده و MCP، نشانی endpoint، کلیدهای API و اطلاعات احراز هویت را پردازش کند. هر اعتباری که در header سفارشی ارائه‌دهنده، بدنهٔ درخواست یا header مخصوص مدل وارد کنید نیز پردازش می‌شود. tokenهای دسترسی و نوسازی OAuth و دادهٔ موقت ورود، از جمله state و PKCE verifier، نیز پردازش می‌شوند. متن تشخیص‌داده‌شدهٔ گفتار از سرویس تشخیص گفتار اندروید دریافت می‌شود.

گفتگوها، تنظیمات و فایل‌ها در فضای خصوصی برنامه روی دستگاه ذخیره می‌شوند. محتوای گفتگو و فایل‌ها به‌صورت جداگانه توسط خود AriAi رمزگذاری نمی‌شود. کلیدهای API ارائه‌دهنده، headerها و بدنهٔ درخواست سفارشی، headerهای اختصاصی مدل، کلیدهای جستجو، اطلاعات احراز هویت MCP، state توکن‌های OAuth و دادهٔ موقت ورود OAuth (از جمله PKCE verifier) پیش از ذخیره با AES و کلیدی که در Android Keystore نگهداری می‌شود رمزگذاری می‌شوند. پشتیبان‌گیری ابری اندروید برای برنامه غیرفعال است. دادهٔ محلی تا زمانی باقی می‌ماند که آن را در AriAi حذف کنید، فضای ذخیره‌سازی برنامه را پاک کنید یا برنامه را حذف کنید؛ پاک‌کردن داده یا حذف برنامه ممکن است اعتبارنامه‌های لازم برای اتصال دوباره را نیز از بین ببرد.

## ارسال داده به خارج از دستگاه

AriAi داده‌ها را به سروری که توسعه‌دهنده اداره کند نمی‌فرستد. داده فقط هنگام پیکربندی یا استفاده از قابلیت مربوطه به سرویس دیگری ارسال می‌شود:

- **ارائه‌دهندهٔ هوش مصنوعی:** با ارسال پیام، زمینهٔ لازم گفتگو و پیوست‌های انتخابی برای پاسخ به endpoint انتخاب‌شده فرستاده می‌شود. اگر مدل از ابزار استفاده کند، آرگومان‌ها و نتیجهٔ ابزار نیز ممکن است در زمینهٔ درخواست قرار گیرند. ارائه‌دهنده ممکن است طبق شرایط و تنظیمات خودش داده را پردازش یا نگهداری کند. در endpoint سفارشی، مسئول پردازش، گردانندهٔ همان endpoint است. اگر OAuth 2.0 را تنظیم کنید، AriAi کد مجوز را با PKCE در token endpoint انتخابی مبادله می‌کند، access token را در header `Authorization` درخواست ارائه‌دهنده می‌فرستد و در صورت نیاز درخواست نوسازی را به همان token endpoint ارسال می‌کند. AriAi client secret OAuth را درخواست یا ذخیره نمی‌کند.
- **سرویس جستجو:** عبارت جستجو به سرویس انتخاب‌شده فرستاده می‌شود و نتیجه ممکن است به‌عنوان زمینه در اختیار ارائه‌دهندهٔ هوش مصنوعی قرار گیرد. کلید API برای احراز هویت به سرویس مربوطه فرستاده می‌شود.
- **ورودی و خروجی صوتی:** AriAi فقط هنگام شروع ورودی صوتی از میکروفون استفاده می‌کند. سرویس تشخیص گفتار انتخاب‌شده در اندروید صدا را برای تبدیل به متن دریافت می‌کند و ممکن است آن را محلی یا از راه دور پردازش کند. AriAi عمداً فایل خام صدای ورودی را ذخیره نمی‌کند. تبدیل متن به گفتار از موتور انتخاب‌شدهٔ اندروید استفاده می‌کند.
- **سرورهای MCP:** اگر MCP را برای یک Agent فعال کنید و ابزارهای مشخصی را مجاز کنید، آرگومان ابزار به سرور MCP پیکربندی‌شده فرستاده و پاسخ آن دریافت می‌شود. گردانندهٔ سرور ممکن است آرگومان‌ها را پردازش یا در گزارش‌های خود نگهداری کند. اعتبارنامهٔ ثابت و OAuth access token در header درخواست فرستاده می‌شود، نه در نشانی URL. در OAuth، مبادلهٔ کد و نوسازی token به token endpoint پیکربندی‌شده ارسال می‌شود. سرورهای MCP و endpointهای OAuth راه‌دور نیازمند HTTPS هستند؛ endpoint محلی توسعه ممکن است از HTTP محلی استفاده کند.
- **خواندن نشانی و مخزن عمومی:** هنگام درخواست خواندن یک نشانی، برنامه همان نشانی را درخواست می‌کند. ابزار اختیاری GitHub فقط برای مخزن عمومی‌ای که شما مشخص می‌کنید، درخواست خواندنی به API عمومی GitHub می‌فرستد. محتوای دریافت‌شده ممکن است سپس در درخواست ارسالی به مدل انتخابی قرار گیرد.

درخواست‌های اینترنتی در صورت پشتیبانی و الزام endpoint از HTTPS استفاده می‌کنند. HTTP ساده مسدود است، جز برای endpoint توسعهٔ محلی روی همین دستگاه. پیش از ارسال اطلاعات به endpoint شخص ثالث یا میزبانی‌شده توسط خودتان، امنیت و سیاست حریم خصوصی آن را بررسی کنید.

## مجوزها و دسترسی دستگاه

برنامه برای ارتباط با سرویس‌هایی که پیکربندی می‌کنید به اینترنت و هنگام شروع ورودی صوتی به میکروفون نیاز دارد. مجوز دوربین فقط هنگام گرفتن عکس برای گفتگو یا بازکردن اسکنر QR ارائه‌دهنده درخواست می‌شود؛ فریم‌های دوربین در برنامه برای همان عکس یا اسکن QR پردازش می‌شوند و عمداً به سرور تحت مدیریت AriAi فرستاده نمی‌شوند. انتخاب رسانه و سند از انتخاب‌گر سیستمی اندروید انجام می‌شود و برنامه فقط به مواردی دسترسی دارد که خودتان انتخاب می‌کنید. استخراج متن PDF/DOCX و OCR فارسی/انگلیسی صفحه‌های اسکن‌شدهٔ PDF با نرم‌افزار همراه برنامه روی دستگاه انجام می‌شود (حداکثر ۲۰ صفحهٔ OCR برای هر PDF) و سند به سرویس OCR فرستاده نمی‌شود. متن استخراج‌شده فقط هنگام ارسال پیام به ارائه‌دهندهٔ هوش مصنوعی انتخابی فرستاده می‌شود. AriAi مجوز مخاطبان، مکان یا شناسهٔ تبلیغاتی درخواست نمی‌کند.

## اشتراک‌گذاری، تبلیغات و عیب‌یابی

AriAi تبلیغ، SDK تحلیل رفتار یا SDK گزارش خرابی ندارد و اطلاعات شخصی را نمی‌فروشد. داده فقط در حد ارائهٔ قابلیتی که انتخاب کرده‌اید با سرویس مربوطه به اشتراک گذاشته می‌شود؛ آن سرویس‌ها تابع شرایط خود هستند. اندروید و ارائه‌دهندگان سرویس ممکن است رویه‌های ثبت گزارش و عیب‌یابی سیستمی خود را داشته باشند.

## انتخاب‌های شما و حذف داده

شما می‌توانید ارائه‌دهنده، سرویس جستجو، سرور MCP و ابزارهای Agent را انتخاب کنید؛ از ارسال اطلاعات حساس خودداری کنید؛ اعتبارنامه‌ها و پیکربندی‌ها را از برنامه حذف کنید؛ گفتگوها و فایل‌های ساخته‌شده را پاک کنید؛ مجوز میکروفون را در تنظیمات اندروید لغو کنید؛ یا استفاده از یک سرویس را متوقف کنید. برای حذف همهٔ داده‌های محلی، فضای ذخیره‌سازی AriAi را پاک یا برنامه را حذف کنید. حذف از AriAi اطلاعاتی را که قبلاً به ارائه‌دهنده، سرویس گفتار، جستجو، GitHub یا سرور MCP رسیده است پاک نمی‌کند؛ برای حذف آن‌ها باید از ابزارهای همان سرویس استفاده کنید.

## کودکان

AriAi ابزاری عمومی است و برای گردآوری اطلاعات کودکان طراحی نشده است. والدین و سرپرستان باید استفادهٔ کودکان از سرویس‌های هوش مصنوعی و ابزارهای MCP را نظارت کنند.

## تغییرات و تماس

در صورت تغییر عملکرد برنامه ممکن است این سیاست به‌روزرسانی شود. نسخهٔ جاری در پیوند مخزن بالا منتشر می‌شود. برای پرسش یا درخواست مرتبط با حریم خصوصی به support@ariai.codes ایمیل بزنید یا از [بخش Issues مخزن AriAi](https://github.com/redxbox/ariai/issues) استفاده کنید. سازنده: وحید مهرابادی، مهندس نرم‌افزار؛ وب‌سایت: www.ariai.codes. Issues عمومی هستند؛ پیام گفتگو، کلید API، اطلاعات احراز هویت، اطلاعات شخصی یا محتوای محرمانه را در آن‌ها منتشر نکنید.
