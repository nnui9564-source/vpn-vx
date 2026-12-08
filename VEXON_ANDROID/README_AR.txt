VEXON — تطبيق أندرويد (النسخة 2.0)
=================================
الملفات: مشروع Gradle كامل. يُبنى على GitHub Actions (لا يُبنى في AIDE).

ما فيه:
- واجهة جديدة بتبويبات (الرئيسية / الإعدادات / الرسائل / حول) وأيقونات أصلية.
- فتح ملفات .vxn من تيليجرام ومديري الملفات (يظهر VEXON في "فتح بواسطة").
- قراءة .vxn المشفرة بمفتاحين (الجديد ثم القديم).
- مزامنة الإعدادات والإشعارات والإعلانات من سيرفر Render، والتحكم عن بُعد وإحصائيات.
- بروتوكولات Xray: vless, vmess, trojan, ss, hysteria2, socks.
- نفق SSH مع payload / SNI عبر مكتبة JSch.

صيغة SSH داخل ملف md/txt (يرسله البوت):
    SSH
    name: اسم
    server: 1.2.3.4:22        (أو  1.2.3.4:22@user:pass  في سطر واحد)
    user: user
    pass: password
    proxy: 5.6.7.8:80         (اختياري)
    payload: CONNECT [host_port] HTTP/1.1[crlf]Host: example.com[crlf][crlf]
    sni: example.com          (اختياري)

الأسرار: مفتاح السيرفر لا يوجد في الكود. يضاف في GitHub كـ Secret باسم VEXON_API_KEY
(Settings > Secrets and variables > Actions > New repository secret) وقيمته = APP_API_KEY من Render.
اختياري: VEXON_SERVER_URL إن تغيّر رابط السيرفر (الافتراضي https://srfr-i8ft.onrender.com).

--- الإصدار 3.0 ---
- واجهة نيون (أسود/وردي) وأيقونة جديدة، وتأثير لمس على كل الأزرار، وصوت وإهتزاز للإشعارات.
- دعم Xray JSON مع الحقن (InjectConfig بوضع PROXY) لـ vmess/vless/trojan/ss.
- دعم WireGuard وروابط الاشتراك (URL) وقوائم Base64.
- فحص سرعة الاتصال بالخوادم، ونسخ الإعداد (اضغط مطولاً على الإعداد)، وسرعة التحميل/الرفع على الرئيسية.
