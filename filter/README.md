# إزالة الموسيقى داخل الشاشة

برنامج صغير يشتغل على الشاشة عن طريق adb: ياخذ صوت التطبيقات، يشيل منه الموسيقى بنموذج محلي، ويشغّله.
ما يحفظ أي صوت، وما يرسل أي شي خارج الشاشة.

## التثبيت (ويندوز)

١. في الشاشة: فعّل **خيارات المطوّر** ثم **تصحيح USB**، واعرف عنوان IP.
٢. نزّل `naqi-tv-filter.zip` من [صفحة الإصدارات](https://github.com/aboumar5/ightanam-tv/releases/latest) وفك ضغطه.
٣. افتح `install.bat` واكتب العنوان، ووافق على الرسالة اللي تطلع على الشاشة.

بعدها أيقونة **«إزالة الموسيقى»** بين تطبيقات الشاشة: كل فتحة تشغّل أو توقف.
بعد كل إعادة تشغيل للشاشة شغّل `start-after-restart.bat`.

## حدود

- يحتاج معالج ARM 32-bit. جُرّب على شاشة واحدة بنظام Android 11.
- بعض التطبيقات تمنع التقاط صوتها.
- فيه تأخير خفيف للصوت عن الصورة، وأحياناً يأثر على المؤثرات أو وضوح الكلام.
- يحتاج «تصحيح USB» وقت التشغيل.

## النموذج

`naqi-tv.onnx` نموذج صغير (GRU) دُرّب على مقاطع من:
[DnR-nonverbal](https://zenodo.org/records/10869063) و[MUSAN](https://www.openslr.org/17/)
و[VocalSet](https://zenodo.org/records/1442513) و[MediaSpeech](https://www.openslr.org/108/). لكل مجموعة ترخيصها.

المكتبة المشغّلة: [ONNX Runtime](https://github.com/microsoft/onnxruntime) (رخصة MIT).
`build.sh` يبني `helper.jar` من `Helper.java` و`Gtcrn.java`، ويحتاج `classes.jar` من حزمة onnxruntime-android في مجلد `ort`.
