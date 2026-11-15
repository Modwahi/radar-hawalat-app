package com.radar.hawalat.core

/**
 * ملف القواعد الوحيد. الأنماط منقولة حرفياً من المواصفات (القسم 4).
 * تُستخدم كـ raw strings (""" """) حتى لا نحتاج لهروب مزدوج لـ \s و \d.
 * عدّل هنا فقط عند الحاجة لإضافة صيغ جديدة.
 */
object Rules {

    /** يبحث في أي مكان في النص. أول فحص بعد المرسل — أهم شرط أمني. */
    const val SECRET =
        """رمز|كود|OTP|PIN|كلمة المرور|كلمة السر|الرقم السري|password|code|TSN|<#>|verification|username|اسم المستخدم|بيانات الاعتماد|التحقق"""

    const val PENDING =
        """لديك حوالة|لديك حواله|^\s*لك حوالة|^\s*لك حواله|حوالتك شبكة موحدة|يرجى مراجعة (اقرب )?نقطة|Please check the nearest Kuraimi|رقم حوالتك من|استلمها من"""

    /** في بداية الرسالة فقط. */
    const val CREDIT =
        """^\s*(أودع|اضيف|اضافة|إضافة|تم إيداع|تم ايداع|تم الايداع|تم التحويل لحسابكم|استلمت|لقد استلمت|You have received|تحويل من مشترك|تم√√ ?إضافة|تم√√ +إيداع|لكم تحويل|قيد لكم|عزيزي العميل تم التحويل لحسابكم|تمت عملية شحن|تم إضافة|تم استلام \d|تم استلام الحوالة \d+ من|صرف حواله|أستلمت|رقم العملية: ?\d+ ?أستلمت|إيداع نقدي)"""

    const val DEBIT =
        """^\s*(تم خصم|خصم|تم سحب|تم√√ +سحب|تم√√ +طلب سحب|تم تحويل|تحويل لـ|ارسال|إرسال|تم دفع|طلب سحب|تم تسديد|تم شراء)|deducted|You have a Trx|Purchase:|insufficient|مشترياتك|تغذية بطاقة|حسب طلب المرسل سيتم|سيتم الغائها|سيتم إلغائها|تم تسليم الحوالة ل|^\s*تم√√ +سداد|^\s*تم سداد|تم التحويل من حسابكم|^\s*مصارفة|تم طلب تنفيذ عملية|تمت عملية على بطاقتكم|تم إرجاع عملية|تغذية بطاقتك|تمّت تغذية|تم دفع|تم استلام حوالتك|تم إستلام حوالتك|تم صرف حوالتك|تم صـرف حوالتك|تم تسليمها|has been delivered|سداد فاتورة"""

    /**
     * إضافة خاصة بإشعارات التطبيقات فقط (لا تمس تصنيف الـ SMS):
     * محافظ العملات الرقمية مثل Trust Wallet تكتب «💰 Received: 199.99 USDT».
     * يُطبَّق فقط إن لم يطابق الإشعار أي قاعدة أخرى.
     */
    const val NOTIFICATION_CREDIT =
        """^[^\p{L}\p{N}]*(Received|You received|Incoming)\b"""

    /** قائمة المرسلين الافتراضية (قابلة للتعديل من الإعدادات). */
    val DEFAULT_SENDERS: List<String> = listOf(
        "KuraimiIMB", "KURAIMI_IMB", "Jaib", "MFloos", "Jawali", "ONE Cash", "Floosak", "BCashWL", "BCash", "Cash",
        "TMBWallet", "AdenCash", "Mahfathati", "QTBShilling", "BinDowalBNK", "BinDowalPAY", "YKB", "ShumulBank",
        "TadhamonBNK", "QIMB", "CACBank", "Tamkeenbank", "AmjaadBank", "AlSalamBank", "BusairiBank", "FADBank",
        "EASY", "ShamilMoney", "grosh-e", "Alinma-Bank", "QutaibiBank", "YemenWallet", "Annajm.Ex", "Emtiaz.ex",
        "TahweelEx", "AlHitarEx", "AlMorisiEx", "AlakwaEx", "Alakwa", "DadeahEXX", "ALMUMAYAZEX", "YemenExpres",
        "AlBarqEx", "hbfast", "Tawseel",
    )

    /** الاسم العربي الظاهر في القناة. المفاتيح بصيغة [Senders.key]. البقية تظهر باسم المرسل. */
    val ARABIC_NAMES: Map<String, String> = mapOf(
        "KuraimiIMB" to "الكريمي", "KURAIMI_IMB" to "الكريمي", "Jaib" to "جيب", "MFloos" to "ام فلوس",
        "Jawali" to "جوالي", "ONE Cash" to "ون كاش", "Floosak" to "فلوسك", "BCashWL" to "بي كاش",
        "BCash" to "بي كاش", "Cash" to "كاش", "TMBWallet" to "تمكين والت", "Tamkeenbank" to "بنك تمكين",
        "AdenCash" to "عدن كاش", "Mahfathati" to "محفظتي", "QTBShilling" to "شلن القطيبي",
        "QutaibiBank" to "بنك القطيبي", "QIMB" to "القطيبي الإسلامي", "BinDowalBNK" to "بنك بن دول",
        "BinDowalPAY" to "بن دول باي", "YKB" to "اليمن والكويت", "ShumulBank" to "بنك الشمول",
        "TadhamonBNK" to "التضامن", "CACBank" to "كاك بنك", "Annajm.Ex" to "النجم", "Emtiaz.ex" to "الامتياز",
    ).mapKeys { Senders.key(it.key) }
}
