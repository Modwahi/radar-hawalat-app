package com.radar.hawalat.app

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.ProgressBar
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.provider.Telephony
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.radar.hawalat.R
import com.radar.hawalat.core.Category
import com.radar.hawalat.core.Classifier
import com.radar.hawalat.core.MessageFormatter
import com.radar.hawalat.core.Senders
import com.radar.hawalat.core.StatusText
import com.radar.hawalat.core.WalletIcons
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private lateinit var settings: AppSettings
    private val ui = Handler(Looper.getMainLooper())
    private val refresher = object : Runnable {
        override fun run() { refresh(); ui.postDelayed(this, 3000) }
    }

    private enum class Tab { HOME, LOG, SETTINGS }
    private var tab = Tab.HOME
    private var logFilter: Store.Status? = null
    private var tokenVisible = false
    private var storeTokenVisible = false
    private var suppressSwitch = false
    private var loadingFields = false

    // ---------- views ----------
    private fun <T : View> v(id: Int): T = findViewById(id)
    private val enabledSwitch by lazy { v<Switch>(R.id.enabledSwitch) }
    private val tokenEdit by lazy { v<EditText>(R.id.tokenEdit) }
    private val chatEdit by lazy { v<EditText>(R.id.chatEdit) }
    private val phoneEdit by lazy { v<EditText>(R.id.phoneEdit) }
    private val storeTokenEdit by lazy { v<EditText>(R.id.storeTokenEdit) }
    private val sendersEdit by lazy { v<EditText>(R.id.sendersEdit) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        settings = AppSettings.get(this)

        // ---- التنقل ----
        v<View>(R.id.navHome).setOnClickListener { showTab(Tab.HOME) }
        v<View>(R.id.navLog).setOnClickListener { showTab(Tab.LOG) }
        v<View>(R.id.navSettings).setOnClickListener { showTab(Tab.SETTINGS) }
        v<View>(R.id.btnSeeAll).setOnClickListener { showTab(Tab.LOG) }
        styleStaticViews()

        // ---- مفتاح التفعيل (مع تأكيد عند الإيقاف) ----
        enabledSwitch.isChecked = settings.enabled
        enabledSwitch.setOnCheckedChangeListener { _, on ->
            if (suppressSwitch) return@setOnCheckedChangeListener
            if (on) setEnabled(true) else confirm(
                "إيقاف الإرسال؟",
                "لن تُرسل أي حوالة جديدة إلى القناة حتى تعيد التشغيل، وسيظهر ⏸️ في مؤشّر الحالة.",
                "إيقاف",
                onYes = { setEnabled(false) },
                onNo = { suppressSwitch = true; enabledSwitch.isChecked = true; suppressSwitch = false },
            )
        }

        // ---- إجراءات سريعة ----
        v<View>(R.id.btnTestMsg).setOnClickListener { sendTestMessage() }
        v<View>(R.id.btnTest50).setOnClickListener { runLast50() }
        v<View>(R.id.btnRetry).setOnClickListener {
            SendWorker.schedule(this, force = true)
            showResult(R.id.actionResult, Tone.INFO, "🔁 بدأت محاولة إرسال ما في الطابور.")
        }
        v<View>(R.id.btnBeat).setOnClickListener { updateHeartbeat() }

        // ---- الإعدادات ----
        loadFields()
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable?) { if (!loadingFields) onFieldsChanged() }
        }
        listOf(tokenEdit, chatEdit, phoneEdit, storeTokenEdit, sendersEdit).forEach { it.addTextChangedListener(watcher) }
        v<TextView>(R.id.btnShowToken).setOnClickListener { toggleToken() }
        v<TextView>(R.id.btnShowStoreToken).setOnClickListener { toggleStoreToken() }
        v<TextView>(R.id.btnCheckStore).setOnClickListener { checkStoreLink() }
        v<TextView>(R.id.btnCheck).setOnClickListener { checkConnection() }
        v<TextView>(R.id.btnSave).setOnClickListener { saveSettings() }
        v<TextView>(R.id.btnDefaults).setOnClickListener {
            confirm("استعادة القائمة الافتراضية؟", "ستُستبدل قائمة المرسلين الحالية بالقائمة الأصلية (${AppSettings.DEFAULT_SENDERS_TEXT.lines().size} مرسلاً). اضغط «حفظ» بعدها.", "استعادة",
                onYes = { sendersEdit.setText(AppSettings.DEFAULT_SENDERS_TEXT) })
        }
        v<TextView>(R.id.btnBattery).setOnClickListener { requestBatteryExemption() }
        v<TextView>(R.id.btnAppInfo).setOnClickListener { openAppInfo() }
        v<TextView>(R.id.btnVendorToggle).setOnClickListener {
            val help = v<TextView>(R.id.vendorHelp)
            val show = help.visibility != View.VISIBLE
            help.visibility = if (show) View.VISIBLE else View.GONE
            (it as TextView).text = (if (show) "▾ " else "▸ ") + "إرشادات حسب نوع الجهاز"
        }
        v<TextView>(R.id.vendorHelp).text = VENDOR_HELP

        // ---- إشعارات التطبيقات ----
        v<TextView>(R.id.btnNotifAccess).setOnClickListener { requestNotificationAccess() }
        v<TextView>(R.id.btnNotifApps).setOnClickListener { pickNotificationApps() }
        v<TextView>(R.id.btnNotifSamples).setOnClickListener { showNotificationSamples() }
        v<TextView>(R.id.btnNotifRecent).setOnClickListener { addFromRecentNotifications() }
        v<TextView>(R.id.btnNotifRestart).setOnClickListener {
            NotificationSource.restart(this)
            toast("أُعيد تشغيل خدمة الإشعارات")
            ui.postDelayed({ refresh() }, 1500)
        }
        v<Switch>(R.id.notifOtherSwitch).apply {
            isChecked = settings.notificationSendOther
            setOnCheckedChangeListener { _, on ->
                settings.notificationSendOther = on
                toast(if (on) "ستُرسل كل إشعارات التطبيقات المختارة" else "ستُرسل الإيداعات والحوالات فقط")
            }
        }
        v<TextView>(R.id.btnResetStats).setOnClickListener {
            confirm("تصفير العدّادات؟", "سيُصفّر عدّاد الرسائل المحجوبة فقط. السجل والطابور لا يتأثران.", "تصفير",
                onYes = { Store.resetCounters(this); refresh(); toast("تم التصفير") })
        }
        v<TextView>(R.id.aboutText).text = buildString {
            append("الإصدار ").append(versionName())
            append("\nيرسل رسائل الحوالات الواردة فقط إلى قناة تيليجرام. رموز التحقق وكلمات السر لا تُرسل أبداً، والخصومات لا تُرسل.")
            append("\nالجهاز: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(" · أندرويد ").append(Build.VERSION.RELEASE)
        }

        // ---- التحديثات ----
        v<TextView>(R.id.btnUpdateNow).setOnClickListener { Updater.knownUpdate(this)?.let { startUpdate(it) } }
        v<TextView>(R.id.btnCheckUpdate).setOnClickListener { checkForUpdate(manual = true) }
        if (Updater.shouldAutoCheck(this)) checkForUpdate(manual = false)

        buildLogFilters()
        showTab(if (settings.isConfigured) Tab.HOME else Tab.SETTINGS)

        if (!hasPerm(Manifest.permission.RECEIVE_SMS)) requestSms()
        Heartbeat.schedule(this)
        Heartbeat.runNow(this) { runOnUiThread { refresh() } }
        StorePresence.sync(this)
    }

    override fun onResume() {
        super.onResume()
        ui.post(refresher)
        // بعض الأجهزة توقف خدمة الإشعارات بعد تحديث التطبيق رغم بقاء الصلاحية: نطلب إعادة ربطها.
        if (settings.notificationApps.isNotEmpty() && NotificationSource.hasAccess(this)) NotificationSource.rebind(this)
    }
    override fun onPause() { super.onPause(); ui.removeCallbacks(refresher) }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (tab != Tab.HOME) showTab(Tab.HOME) else super.onBackPressed()
    }

    // =====================================================================
    // التبويبات
    // =====================================================================
    private fun showTab(t: Tab) {
        val changed = tab != t
        tab = t
        val views = mapOf(Tab.HOME to R.id.tabHome, Tab.LOG to R.id.tabLog, Tab.SETTINGS to R.id.tabSettings)
        views.forEach { (tt, id) -> v<View>(id).visibility = if (tt == t) View.VISIBLE else View.GONE }
        // انتقال ناعم بين التبويبات
        v<View>(views.getValue(t)).apply {
            if (changed) {
                alpha = 0f; translationY = dp(18).toFloat()
                animate().alpha(1f).translationY(0f).setDuration(240).setInterpolator(DecelerateInterpolator()).start()
            }
        }
        val nav = listOf(
            Triple(Tab.HOME, R.id.navHomeIcon, R.id.navHomeLabel),
            Triple(Tab.LOG, R.id.navLogIcon, R.id.navLogLabel),
            Triple(Tab.SETTINGS, R.id.navSettingsIcon, R.id.navSettingsLabel),
        )
        for ((tt, iconId, labelId) in nav) {
            val active = tt == t
            v<ImageView>(iconId).apply {
                imageTintList = ColorStateList.valueOf(color(if (active) R.color.primary_text_btn else R.color.text2))
                background = if (active) getDrawable(R.drawable.bg_nav_indicator) else null
                if (active && changed) { scaleX = 0.8f; scaleY = 0.8f; animate().scaleX(1f).scaleY(1f).setDuration(200).start() }
            }
            v<TextView>(labelId).apply {
                setTextColor(color(if (active) R.color.primary_text_btn else R.color.text2))
                setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
        }
        lastLogSig = ""
        refresh()
    }

    // =====================================================================
    // لمسات التصميم
    // =====================================================================
    private var heroTone: Tone? = null
    private var pulse: ObjectAnimator? = null
    private var lastRecentSig = ""
    private var lastLogSig = ""
    private val shownNumbers = HashMap<Int, Int>()

    /** ألوان دوائر الإجراءات السريعة وشكل الشارات — تُضبط مرة واحدة. */
    private fun styleStaticViews() {
        listOf(R.id.icTestMsg, R.id.icTest50, R.id.icRetry, R.id.icBeat)
            .forEach { id -> v<View>(id).background = rounded(color(R.color.surface), 999f) }
        v<View>(R.id.statusIcon).background = rounded(0x33FFFFFF, 999f)
        v<View>(R.id.headerPillBox).background = rounded(0x2EFFFFFF, 999f)
        v<View>(R.id.pulseDot).background = rounded(color(R.color.ring_ok), 999f)
        v<View>(R.id.heroBadge).background = rounded(0x1FFFFFFF, 12f)
        pulse = ObjectAnimator.ofFloat(v<View>(R.id.pulseDot), View.ALPHA, 1f, 0.25f).apply {
            duration = 900; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE; start()
        }
    }

    /**
     * الترويسة بلون هوية الرادار الثابت (سماء ليلية)، وفي خلفيتها حلقات رادار وشعاع مسح.
     * الحالة تظهر في لون الحلقات والنقطة النابضة: أخضر يعمل · كهرماني انتبه · أحمر متوقف.
     */
    private fun applyHeroTone(tone: Tone) {
        if (heroTone == tone) return
        heroTone = tone
        val ring = color(when (tone) { Tone.OK, Tone.INFO -> R.color.ring_ok; Tone.WARN -> R.color.ring_warn; Tone.BAD -> R.color.ring_bad })
        val d = resources.displayMetrics.density
        fun grad(bottomRadius: Float) = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(color(R.color.hero_start), color(R.color.hero_end))).apply {
            val r = bottomRadius * d
            cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
        }
        fun withRings(base: GradientDrawable, sizeDp: Int, insetLeftDp: Int, insetTopDp: Int): android.graphics.drawable.Drawable {
            val rings = getDrawable(R.drawable.ic_radar_rings)!!.mutate().apply { setTint(ring) }
            return android.graphics.drawable.LayerDrawable(arrayOf(base, rings)).apply {
                setLayerGravity(1, Gravity.TOP or Gravity.LEFT)
                setLayerSize(1, (sizeDp * d).toInt(), (sizeDp * d).toInt())
                setLayerInsetLeft(1, (insetLeftDp * d).toInt())
                setLayerInsetTop(1, (insetTopDp * d).toInt())
            }
        }
        v<View>(R.id.hero).background = withRings(grad(32f), 240, -60, -40)
        v<View>(R.id.logHeader).background = withRings(grad(0f), 150, -40, -60)
        v<View>(R.id.settingsHeader).background = withRings(grad(0f), 150, -40, -60)
        window.statusBarColor = color(R.color.hero_start)
        v<View>(R.id.pulseDot).background = rounded(ring, 999f)
        // النبض فقط عندما يعمل كل شيء
        if (tone == Tone.OK) { if (pulse?.isStarted != true) pulse?.start() } else { pulse?.cancel(); v<View>(R.id.pulseDot).alpha = 1f }
    }

    /** عدّاد يتحرك من القيمة السابقة إلى الجديدة. */
    private fun animateNumber(id: Int, value: Int) {
        val tv = v<TextView>(id)
        val from = shownNumbers[id]
        shownNumbers[id] = value
        if (from == null || from == value) { tv.text = value.toString(); return }
        ValueAnimator.ofInt(from, value).apply {
            duration = 500; interpolator = DecelerateInterpolator()
            addUpdateListener { tv.text = (it.animatedValue as Int).toString() }
            start()
        }
    }

    // =====================================================================
    // التحديث الدوري للشاشة
    // =====================================================================
    private data class Snapshot(
        val queue: Int,
        val log: List<Store.LogEntry>,
        val blocked: Int,
        val counters: Map<String, Int>,
        val hb: Heartbeat.State,
    )

    private fun refresh() {
        thread {
            val snap = Snapshot(
                queue = Store.outboxSize(this),
                log = Store.log(this),
                blocked = Store.blockedTotal(this),
                counters = listOf(Category.BLOCK_SECRET, Category.BLOCK_DEBIT, Category.IGNORE, Category.OTHER).associate { it.name to Store.counter(this, it.name) } +
                    ("DUPLICATE" to Store.counter(this, "DUPLICATE")),
                hb = Heartbeat.state(this),
            )
            runOnUiThread { if (!isFinishing) render(snap) }
        }
    }

    private fun render(s: Snapshot) {
        val now = System.currentTimeMillis()
        renderUpdateCard()
        val smsOk = hasPerm(Manifest.permission.RECEIVE_SMS)
        val batteryOk = isIgnoringBattery()

        // ---- الترويسة ----
        v<TextView>(R.id.headerSub).text = "${settings.phoneName} · v${versionName()}"

        // ---- بطاقة الحالة ----
        data class St(val icon: String, val title: String, val sub: String, val tone: Tone, val action: String?, val onAction: (() -> Unit)?)
        val st = when {
            !smsOk -> St("🔴", "لا يلتقط الرسائل", "صلاحية استقبال SMS غير ممنوحة.", Tone.BAD, "منح صلاحية SMS") { requestSms() }
            !settings.isConfigured -> St("⚙️", "يحتاج إعداد", "أدخل توكن البوت ومعرّف القناة.", Tone.WARN, "فتح الإعدادات") { showTab(Tab.SETTINGS) }
            !settings.enabled -> St("⏸️", "الإرسال موقوف", "الرسائل الواردة لن تُرسل إلى القناة.", Tone.WARN, "تشغيل الإرسال") { enabledSwitch.isChecked = true }
            s.hb.error.isNotBlank() && !s.hb.error.startsWith("تعذّر التثبيت") ->
                St("🟠", "لا يصل إلى تيليجرام", s.hb.error, Tone.WARN, "أعد المحاولة") { updateHeartbeat() }
            s.queue > 0 -> St("🟡", "يعمل · ${s.queue} في الطابور", "ستُرسل عند توفر الإنترنت.", Tone.WARN, "أعد الإرسال الآن") { SendWorker.schedule(this, force = true) }
            !batteryOk -> St("🟢", "يعمل", "لكن التطبيق غير معفى من تحسين البطارية — قد يتوقف.", Tone.OK, "طلب الإعفاء") { requestBatteryExemption() }
            else -> St("🟢", "يعمل ويراقب الرسائل", Store.lastSent(this)?.let { "آخر حوالة: ${it.first} · ${MessageFormatter.ago(it.second, now)}" } ?: "لم تُرسل أي حوالة بعد.", Tone.OK, null, null)
        }
        applyHeroTone(st.tone)
        v<TextView>(R.id.statusIcon).text = st.icon
        v<TextView>(R.id.statusTitle).text = st.title
        v<TextView>(R.id.statusSub).text = st.sub
        v<TextView>(R.id.statusAction).apply {
            visibility = if (st.action != null) View.VISIBLE else View.GONE
            text = st.action
            setOnClickListener { st.onAction?.invoke() }
        }
        if (enabledSwitch.isChecked != settings.enabled) {
            suppressSwitch = true; enabledSwitch.isChecked = settings.enabled; suppressSwitch = false
        }
        v<TextView>(R.id.headerPill).text = when (st.tone) { Tone.OK -> "يعمل"; Tone.WARN -> "انتبه"; Tone.BAD -> "متوقف"; Tone.INFO -> "" }

        // ---- الأرقام ----
        animateNumber(R.id.statSent, s.log.count { it.status == Store.Status.SENT && MessageFormatter.sameDay(it.sentAt, now) })
        animateNumber(R.id.statQueue, s.queue)
        v<TextView>(R.id.statQueue).setTextColor(color(if (s.queue > 0) R.color.warn else R.color.text))
        animateNumber(R.id.statBlocked, s.blocked)
        v<View>(R.id.tileSent).setOnClickListener { showTab(Tab.LOG) }
        v<View>(R.id.tileQueue).setOnClickListener { if (s.queue > 0) SendWorker.schedule(this, force = true); toast(if (s.queue > 0) "جارٍ إرسال ما في الطابور…" else "الطابور فارغ ✓") }
        v<View>(R.id.tileBlocked).setOnClickListener {
            info("الرسائل المحجوبة", buildString {
                append("🔒 رموز تحقق وكلمات سر: ").append(s.counters[Category.BLOCK_SECRET.name]).append('\n')
                append("⛔ خصومات ومشتريات: ").append(s.counters[Category.BLOCK_DEBIT.name]).append('\n')
                append("👤 مرسلون غير ماليين: ").append(s.counters[Category.IGNORE.name]).append('\n')
                append("🔔 إشعارات تطبيقات أخرى (عروض وتنبيهات): ").append(s.counters[Category.OTHER.name]).append('\n')
                append("♻️ رسائل مكررة: ").append(s.counters["DUPLICATE"]).append("\n\n")
                append("نص هذه الرسائل لا يُحفظ في أي مكان — عدّاد فقط.")
            })
        }

        // ---- الجاهزية ----
        renderChecklist(smsOk, batteryOk, s.hb)

        // ---- آخر العمليات ----
        val recentSig = s.log.take(5).joinToString { "${it.id}:${it.status}" } + MessageFormatter.dayLabel(now, now)
        if (recentSig != lastRecentSig) {
            lastRecentSig = recentSig
            val recent = v<LinearLayout>(R.id.recentList)
            recent.removeAllViews()
            if (s.log.isEmpty()) recent.addView(hint("لا توجد عمليات بعد. ستظهر هنا كل حوالة تُرسل للقناة."))
            s.log.take(5).forEachIndexed { i, e -> recent.addView(logRow(e, now, compact = true).also { fadeIn(it, i) }) }
        }

        // ---- سطر المؤشّر ----
        val stLink = StorePresence.state(this)
        val hbBase = when {
            s.hb.lastOkAt == 0L -> "📌 مؤشّر الحالة في القناة: لم يُحدَّث بعد"
            else -> "📌 مؤشّر الحالة في القناة: آخر تحديث ${MessageFormatter.ago(s.hb.lastOkAt, now)} (${MessageFormatter.formatClock(s.hb.lastOkAt)})"
        }
        val storeLine = when {
            stLink.pairStatus == "pending" -> "\n📡 المتجر: ⏳ بانتظار موافقة الإدارة"
            stLink.pairStatus == "rejected" -> "\n📡 المتجر: ❌ مرفوض من الإدارة"
            !stLink.linked -> ""
            stLink.wsConnected -> "\n📡 المتجر: 🟢 متصل مباشر${if (stLink.deviceName.isNotBlank()) " (${stLink.deviceName})" else ""}"
            stLink.lastOkAt > 0 && now - stLink.lastOkAt <= 90_000L -> "\n📡 المتجر: 🟢 متصل (Heartbeat)"
            else -> "\n📡 المتجر: 🔴 غير متصل حالياً"
        }
        v<TextView>(R.id.heartbeatLine).text = hbBase + storeLine

        // ---- حالة ربط المتجر في الإعدادات ----
        val (sTone, sTxt) = when {
            !settings.enabled -> Tone.WARN to "⏸️ الربط متوقف لأن الإرسال موقوف في التطبيق."
            stLink.pairStatus == "pending" -> Tone.WARN to "⏳ تم إرسال طلب ربط تلقائي للمتجر — افتح لوحة التحكم أو تيليجرام واضغط «✅ اعتماد الجهاز»."
            stLink.pairStatus == "rejected" -> Tone.BAD to "❌ تم رفض هذا الجهاز من الإدارة."
            !stLink.linked -> Tone.INFO to "⏳ جارٍ طلب الربط التلقائي بالمتجر…"
            stLink.wsConnected -> Tone.OK to "🟢 متصل بالمتجر مباشرة (WebSocket)${if (stLink.deviceName.isNotBlank()) " · ${stLink.deviceName}" else ""}"
            stLink.lastOkAt > 0 && now - stLink.lastOkAt <= 90_000L ->
                Tone.OK to "🟢 متصل بالمتجر (Heartbeat) · آخر نبضة ${MessageFormatter.ago(stLink.lastOkAt, now)}"
            stLink.error.isNotBlank() -> Tone.BAD to "❌ ${stLink.error}"
            else -> Tone.WARN to "⏳ جارٍ الاتصال بسيرفر المتجر…"
        }
        showResult(R.id.storeLinkStatus, sTone, sTxt)

        // ---- السجل ----
        if (tab == Tab.LOG) renderLog(s.log, now)

        // ---- البطارية ----
        v<TextView>(R.id.batteryText).text =
            if (batteryOk) "✅ التطبيق معفى من تحسين البطارية." else "❌ التطبيق غير معفى من تحسين البطارية — قد يوقفه النظام في الخلفية."
        v<View>(R.id.btnBattery).visibility = if (batteryOk) View.GONE else View.VISIBLE
        v<TextView>(R.id.sendersCount).text = "${Senders.parse(sendersEdit.text.toString()).size} مرسل"
        renderNotificationCard()
    }

    private fun renderNotificationCard() {
        val access = NotificationSource.hasAccess(this)
        val apps = settings.notificationApps
        val names = apps.map { NotificationSource.appLabel(this, it) }.sorted()
        val (tone, text) = when {
            apps.isEmpty() && !access -> Tone.INFO to "غير مفعّل. امنح الصلاحية ثم اختر تطبيقات البنوك والمحافظ."
            apps.isEmpty() -> Tone.WARN to "✅ الصلاحية ممنوحة، لكن لم تختر أي تطبيق بعد."
            !access -> Tone.BAD to "❌ صلاحية قراءة الإشعارات غير ممنوحة — لن تُلتقط إشعارات: ${names.joinToString("، ")}"
            else -> Tone.OK to "✅ يعمل ويراقب ${apps.size} تطبيق: ${names.joinToString("، ")}"
        }
        showResult(R.id.notifStatus, tone, text)
        val d = NotificationSource.diagnostics(this)
        val now = System.currentTimeMillis()
        v<TextView>(R.id.notifDiag).text = when {
            !access -> ""
            d.lastAnyAt == 0L -> "⚠️ الخدمة لم تستقبل أي إشعار بعد. إن وصلتك إشعارات ولم يتغير هذا السطر، اضغط «إعادة تشغيل خدمة الإشعارات»."
            else -> "🩺 الخدمة تستقبل الإشعارات · آخر إشعار (من أي تطبيق): ${MessageFormatter.ago(d.lastAnyAt, now)}"
        }
        v<View>(R.id.btnNotifRestart).visibility = if (access) View.VISIBLE else View.GONE
        v<View>(R.id.btnNotifRecent).visibility = if (access) View.VISIBLE else View.GONE
        v<View>(R.id.btnNotifAccess).visibility = if (access) View.GONE else View.VISIBLE
        v<TextView>(R.id.btnNotifApps).text = if (apps.isEmpty()) "اختيار التطبيقات" else "تعديل التطبيقات المختارة (${apps.size})"
    }

    // =====================================================================
    // قائمة الجاهزية
    // =====================================================================
    private fun renderChecklist(smsOk: Boolean, batteryOk: Boolean, hb: Heartbeat.State) {
        data class Item(val ok: Boolean, val title: String, val fix: String, val action: () -> Unit)
        val connected = hb.lastOkAt > 0 && (hb.error.isBlank() || hb.error.startsWith("تعذّر التثبيت"))
        val items = listOf(
            Item(smsOk, "صلاحية استقبال الرسائل", "اضغط للمنح") { if (!smsOk) requestSms() },
            Item(batteryOk, "الإعفاء من تحسين البطارية", "اضغط للطلب") { if (!batteryOk) requestBatteryExemption() },
            Item(settings.isConfigured, "توكن البوت ومعرّف القناة", "اضغط للإدخال") { showTab(Tab.SETTINGS) },
            Item(connected, "الاتصال بالقناة", "اضغط للفحص") { showTab(Tab.SETTINGS); checkConnection() },
            Item(hb.pinned, "مؤشّر الحالة مثبّت في القناة", "يحتاج صلاحية «تعديل/تثبيت» للبوت") { updateHeartbeat() },
            Item(settings.enabled, "الإرسال مفعّل", "اضغط للتشغيل") { enabledSwitch.isChecked = true },
        ) + (if (settings.notificationApps.isEmpty()) emptyList() else listOf(
            Item(NotificationSource.hasAccess(this), "قراءة إشعارات تطبيقات البنوك", "اضغط لمنح الصلاحية") { requestNotificationAccess() },
        ))
        val list = v<LinearLayout>(R.id.checklist)
        val sig = items.joinToString { if (it.ok) "1" else "0" }
        val done = items.count { it.ok }
        val bar = v<ProgressBar>(R.id.readyBar)
        val target = done * 1000 / items.size
        if (bar.progress != target) ObjectAnimator.ofInt(bar, "progress", bar.progress, target).setDuration(600).start()
        v<View>(R.id.readyAll).visibility = if (done == items.size) View.VISIBLE else View.GONE
        v<TextView>(R.id.readyScore).apply {
            text = "$done / ${items.size}"
            setTextColor(color(if (done == items.size) R.color.ok else R.color.warn))
            background = rounded(color(if (done == items.size) R.color.ok_bg else R.color.warn_bg), 999f)
        }
        if (list.tag == sig) return
        list.tag = sig
        list.removeAllViews()
        // نعرض فقط البنود الناقصة — الجاهز لا يحتاج انتباه.
        items.filter { !it.ok }.forEach { item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(9), dp(10), dp(9))
                background = getDrawable(R.drawable.bg_row)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                if (!item.ok) setOnClickListener { item.action() }
            }
            row.addView(TextView(this).apply {
                text = if (item.ok) "✓" else "!"
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                setTextColor(color(if (item.ok) R.color.ok else R.color.bad))
                background = rounded(color(if (item.ok) R.color.ok_bg else R.color.bad_bg), 999f)
                layoutParams = LinearLayout.LayoutParams(dp(26), dp(26))
            })
            row.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(10) }
                addView(TextView(context).apply { text = item.title; textSize = 14f; setTextColor(color(R.color.text)) })
                if (!item.ok) addView(TextView(context).apply { text = item.fix; textSize = 12f; setTextColor(color(R.color.bad)) })
            })
            if (!item.ok) row.addView(TextView(this).apply { text = "‹"; textSize = 20f; setTextColor(color(R.color.text2)) })
            list.addView(row)
        }
    }

    // =====================================================================
    // السجل
    // =====================================================================
    private fun buildLogFilters() {
        val box = v<LinearLayout>(R.id.logFilters)
        box.removeAllViews()
        listOf<Pair<String, Store.Status?>>("الكل" to null, "✅ أُرسلت" to Store.Status.SENT, "⏳ في الطابور" to Store.Status.QUEUED, "❌ فشلت" to Store.Status.FAILED)
            .forEach { (label, status) ->
                box.addView(TextView(this).apply {
                    text = label
                    textSize = 13f
                    setPadding(dp(14), dp(7), dp(14), dp(7))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) }
                    tag = status
                    setOnClickListener { logFilter = status; styleFilters(); lastLogSig = ""; refresh() }
                })
            }
        styleFilters()
    }

    private fun styleFilters() {
        val box = v<LinearLayout>(R.id.logFilters)
        for (i in 0 until box.childCount) {
            val chip = box.getChildAt(i) as TextView
            val on = chip.tag == logFilter
            chip.setTextColor(color(if (on) R.color.on_primary else R.color.text))
            chip.setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
            chip.background = rounded(color(if (on) R.color.primary else R.color.surface), 999f, if (on) 0 else color(R.color.stroke))
        }
    }

    private fun renderLog(log: List<Store.LogEntry>, now: Long) {
        val items = log.filter { logFilter == null || it.status == logFilter }
        val sig = "$logFilter|" + items.joinToString { "${it.id}:${it.status}" } + MessageFormatter.dayLabel(now, now)
        if (sig == lastLogSig) return
        lastLogSig = sig
        v<TextView>(R.id.logCount).text = "${log.size} عملية"
        val list = v<LinearLayout>(R.id.logList)
        list.removeAllViews()
        if (items.isEmpty()) {
            list.addView(hint(if (log.isEmpty()) "السجل فارغ. كل حوالة تُرسل للقناة ستظهر هنا (آخر ${Store.LOG_MAX} عملية)." else "لا توجد عمليات بهذا الفلتر.").apply {
                gravity = Gravity.CENTER; setPadding(0, dp(40), 0, 0)
            })
            return
        }
        var lastDay = ""
        items.forEach { e ->
            val day = MessageFormatter.dayLabel(e.receivedAt, now)
            if (day != lastDay) {
                lastDay = day
                list.addView(TextView(this).apply {
                    text = day
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(color(R.color.text2))
                    setPadding(dp(4), dp(16), dp(4), dp(4))
                })
            }
            list.addView(logRow(e, now, compact = false).also { fadeIn(it, list.childCount) })
        }
    }

    private fun logRow(e: Store.LogEntry, now: Long, compact: Boolean): View {
        val (fg, bg) = when (e.status) {
            Store.Status.SENT -> R.color.ok to R.color.ok_bg
            Store.Status.QUEUED -> R.color.warn to R.color.warn_bg
            Store.Status.FAILED -> R.color.bad to R.color.bad_bg
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = if (compact) getDrawable(R.drawable.bg_row) else getDrawable(R.drawable.bg_card)
            if (!compact) elevation = dp(1).toFloat()
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
        }
        row.addView(avatarFor(e.senderName, e.isNotification, e.category))
        row.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(10) }
            addView(TextView(context).apply {
                text = e.senderName
                textSize = 15f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); setTextColor(color(R.color.text))
            })
            addView(TextView(context).apply {
                text = buildString {
                    append(MessageFormatter.sourceTag(e.source)).append(" · ")
                    append(e.category.emoji).append(' ').append(e.category.labelAr).append(" · ").append(MessageFormatter.formatClock(e.receivedAt))
                    if (compact && !MessageFormatter.sameDay(e.receivedAt, now)) append(" · ").append(MessageFormatter.dayLabel(e.receivedAt, now))
                    if (e.status == Store.Status.SENT && e.sentAt - e.receivedAt > MessageFormatter.LATE_THRESHOLD_MS) append(" · ⏳ متأخرة")
                }
                textSize = 12f; setTextColor(color(R.color.text2))
            })
            if (!compact && e.status != Store.Status.SENT && e.error.isNotBlank()) addView(TextView(context).apply {
                text = e.error; textSize = 12f; setTextColor(color(R.color.bad)); setPadding(0, dp(3), 0, 0)
            })
        })
        row.addView(TextView(this).apply {
            text = e.status.labelAr
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(color(fg))
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = rounded(color(bg), 999f)
        })
        return row
    }

    // =====================================================================
    // الإعدادات
    // =====================================================================
    private fun loadFields() {
        loadingFields = true
        tokenEdit.setText(settings.token)
        chatEdit.setText(settings.chatId)
        phoneEdit.setText(settings.phoneName)
        storeTokenEdit.setText(settings.storeDeviceToken)
        sendersEdit.setText(settings.sendersText)
        loadingFields = false
        onFieldsChanged()
    }

    private fun isDirty() =
        tokenEdit.text.toString().trim() != settings.token ||
            chatEdit.text.toString().trim() != settings.chatId ||
            phoneEdit.text.toString().trim() != settings.phoneName ||
            storeTokenEdit.text.toString().trim() != settings.storeDeviceToken ||
            Senders.parse(sendersEdit.text.toString()) != Senders.parse(settings.sendersText)

    private fun onFieldsChanged() {
        v<View>(R.id.unsavedHint).visibility = if (isDirty()) View.VISIBLE else View.GONE
        v<TextView>(R.id.sendersCount).text = "${Senders.parse(sendersEdit.text.toString()).size} مرسل"
    }

    private fun toggleToken() {
        tokenVisible = !tokenVisible
        val pos = tokenEdit.selectionEnd
        tokenEdit.inputType = InputType.TYPE_CLASS_TEXT or
            if (tokenVisible) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_TEXT_VARIATION_PASSWORD
        tokenEdit.setSelection(pos.coerceIn(0, tokenEdit.text.length))
        v<TextView>(R.id.btnShowToken).text = if (tokenVisible) "🙈" else "👁"
    }

    private fun toggleStoreToken() {
        storeTokenVisible = !storeTokenVisible
        val pos = storeTokenEdit.selectionEnd
        storeTokenEdit.inputType = InputType.TYPE_CLASS_TEXT or
            if (storeTokenVisible) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_TEXT_VARIATION_PASSWORD
        storeTokenEdit.setSelection(pos.coerceIn(0, storeTokenEdit.text.length))
        v<TextView>(R.id.btnShowStoreToken).text = if (storeTokenVisible) "🙈" else "👁"
    }

    private fun checkStoreLink() {
        if (isDirty() && !saveSettings(silent = true)) return
        showResult(R.id.storeLinkStatus, Tone.INFO, "⏳ جارٍ فحص الربط مع المتجر…")
        thread {
            if (!settings.isStoreLinked) {
                val pr = StorePresence.requestOrPollPairSync(this)
                if (pr.ok && pr.status == "approved") {
                    StorePresence.sync(this)
                    val hb = StorePresence.sendHeartbeatSync(this)
                    runOnUiThread {
                        if (hb.ok) {
                            val bat = hb.battery?.let { " · البطارية $it%" } ?: ""
                            showResult(R.id.storeLinkStatus, Tone.OK, "✅ تم الاعتماد والاتصال بالمتجر: ${hb.deviceName.ifBlank { settings.phoneName }}$bat")
                        } else {
                            showResult(R.id.storeLinkStatus, Tone.WARN, "✅ تم اعتماد الجهاز — جارٍ الاتصال…")
                        }
                        refresh()
                    }
                    return@thread
                }
                runOnUiThread {
                    when {
                        pr.ok && pr.status == "pending" ->
                            showResult(R.id.storeLinkStatus, Tone.WARN, "⏳ طلب الربط وصل للمتجر — افتح لوحة التحكم أو تيليجرام واضغط «✅ اعتماد الجهاز».")
                        pr.ok && pr.status == "rejected" ->
                            showResult(R.id.storeLinkStatus, Tone.BAD, "❌ تم رفض هذا الجهاز من الإدارة.")
                        else -> showResult(R.id.storeLinkStatus, Tone.BAD, "❌ ${pr.error}")
                    }
                    refresh()
                }
                return@thread
            }
            val res = StorePresence.sendHeartbeatSync(this)
            if (res.ok) StorePresence.sync(this)
            runOnUiThread {
                if (res.ok) {
                    val bat = res.battery?.let { " · البطارية $it%" } ?: ""
                    showResult(R.id.storeLinkStatus, Tone.OK, "✅ متصل بالمتجر بنجاح: ${res.deviceName.ifBlank { settings.phoneName }}$bat")
                } else {
                    showResult(R.id.storeLinkStatus, Tone.BAD, "❌ ${res.error}")
                }
                refresh()
            }
        }
    }

    /** يتحقق من الحقول ويعرض الخطأ تحت الحقل نفسه. */
    private fun validate(): Boolean {
        var ok = true
        val token = tokenEdit.text.toString().trim()
        val chat = chatEdit.text.toString().trim()
        val storeTok = storeTokenEdit.text.toString().trim()
        if (token.isNotEmpty() && !TOKEN_RE.matches(token)) { tokenEdit.error = "صيغة التوكن غير صحيحة (مثال: 123456789:AA…)"; ok = false }
        if (chat.isNotEmpty() && !CHAT_RE.matches(chat)) { chatEdit.error = "يجب أن يكون رقماً مثل ‎-100… أو @اسم_القناة"; ok = false }
        if (storeTok.isNotEmpty() && !storeTok.startsWith("rdr_")) { storeTokenEdit.error = "مفتاح الجهاز يجب أن يبدأ بـ rdr_"; ok = false }
        if (Senders.parse(sendersEdit.text.toString()).isEmpty()) { sendersEdit.error = "القائمة فارغة — لن تُرسل أي رسالة"; ok = false }
        return ok
    }

    private fun saveSettings(silent: Boolean = false): Boolean {
        if (!validate()) { toast("صحّح الحقول المعلّمة أولاً"); return false }
        val chatChanged = chatEdit.text.toString().trim() != settings.chatId
        val manualTokChanged = storeTokenEdit.text.toString().trim() != settings.storeDeviceToken
        settings.token = tokenEdit.text.toString()
        settings.chatId = chatEdit.text.toString()
        settings.phoneName = phoneEdit.text.toString()
        settings.storeDeviceToken = storeTokenEdit.text.toString()
        if (manualTokChanged && settings.storeDeviceToken.startsWith("rdr_")) {
            settings.storePairStatus = "approved"
        } else if (manualTokChanged && settings.storeDeviceToken.isBlank()) {
            settings.storePairStatus = ""
        }
        settings.sendersText = Senders.parse(sendersEdit.text.toString()).joinToString("\n")
        loadFields()
        SendWorker.schedule(this, force = true)
        Heartbeat.runNow(this) { runOnUiThread { refresh() } }
        StorePresence.sync(this)
        if (settings.isStoreLinked && settings.enabled) {
            thread {
                StorePresence.sendHeartbeatSync(this)
                runOnUiThread { if (!isFinishing) refresh() }
            }
        }
        if (!silent) toast(if (chatChanged) "تم الحفظ — سيُنشأ مؤشّر حالة في القناة الجديدة" else "تم الحفظ ✓")
        refresh()
        return true
    }

    /** فحص شامل: التوكن، القناة، وصلاحيات البوت فيها. */
    private fun checkConnection() {
        if (isDirty() && !saveSettings(silent = true)) return
        if (!settings.isConfigured) { showResult(R.id.checkResult, Tone.BAD, "أدخل التوكن ومعرّف القناة أولاً."); return }
        showResult(R.id.checkResult, Tone.INFO, "⏳ جارٍ الفحص…")
        thread {
            val token = settings.token; val chat = settings.chatId
            val lines = mutableListOf<String>()
            var tone = Tone.OK
            val me = TelegramClient.getMe(token)
            if (!me.ok) {
                lines += "❌ التوكن غير صحيح أو لا يوجد إنترنت: ${me.description.ifBlank { "HTTP ${me.httpCode}" }}"
                tone = Tone.BAD
            } else {
                val botId = me.result?.optLong("id") ?: 0
                lines += "✅ البوت: @${me.result?.optString("username")}"
                val ch = TelegramClient.getChat(token, chat)
                if (!ch.ok) {
                    lines += "❌ القناة: ${ch.description} — تأكد من Chat ID وأن البوت مضاف للقناة."
                    tone = Tone.BAD
                } else {
                    lines += "✅ القناة: ${ch.result?.optString("title")}"
                    val m = TelegramClient.getChatMember(token, chat, botId).result
                    val status = m?.optString("status") ?: ""
                    if (status != "administrator" && status != "creator") {
                        lines += "❌ البوت ليس مشرفاً في القناة."
                        tone = Tone.BAD
                    } else {
                        fun perm(key: String, label: String, required: Boolean) {
                            val has = m?.optBoolean(key, false) == true
                            lines += (if (has) "✅ " else if (required) "❌ " else "⚠️ ") + label
                            if (!has) tone = if (required) Tone.BAD else if (tone == Tone.OK) Tone.WARN else tone
                        }
                        perm("can_post_messages", "صلاحية نشر الرسائل (ضرورية)", required = true)
                        perm("can_edit_messages", "صلاحية تعديل الرسائل (لتحديث وتثبيت مؤشّر الحالة)", required = false)
                    }
                }
            }
            runOnUiThread {
                showResult(R.id.checkResult, tone, lines.joinToString("\n"))
                if (tone != Tone.BAD) Heartbeat.runNow(this) { runOnUiThread { refresh() } }
            }
        }
    }

    // =====================================================================
    // إجراءات
    // =====================================================================
    private fun setEnabled(on: Boolean) {
        settings.enabled = on
        StorePresence.sync(this)
        refresh()
        Heartbeat.runNow(this) { runOnUiThread { refresh() } }
        toast(if (on) "تم تشغيل الإرسال ▶️" else "تم إيقاف الإرسال ⏸️")
    }

    private fun sendTestMessage() {
        if (!settings.isConfigured) { showResult(R.id.actionResult, Tone.BAD, "❌ أدخل التوكن ومعرّف القناة أولاً."); showTab(Tab.SETTINGS); return }
        showResult(R.id.actionResult, Tone.INFO, "⏳ جارٍ الإرسال…")
        thread {
            val r = TelegramClient.sendMessage(settings.token, settings.chatId, "✅ تجربة من ${settings.phoneName}", html = false)
            runOnUiThread {
                if (r.ok) showResult(R.id.actionResult, Tone.OK, "✅ وصلت الرسالة التجريبية إلى القناة.")
                else showResult(R.id.actionResult, Tone.BAD, "❌ فشل الإرسال: ${explain(r)}")
            }
        }
    }

    private fun updateHeartbeat() {
        if (!settings.isConfigured) { showTab(Tab.SETTINGS); return }
        showResult(R.id.actionResult, Tone.INFO, "⏳ جارٍ تحديث مؤشّر الحالة…")
        Heartbeat.runNow(this) {
            val st = Heartbeat.state(this)
            runOnUiThread {
                when {
                    st.error.isBlank() -> showResult(R.id.actionResult, Tone.OK, "📌 تم تحديث مؤشّر الحالة المثبّت في القناة.")
                    st.error.startsWith("تعذّر التثبيت") -> showResult(R.id.actionResult, Tone.WARN, "📌 تحدّث المؤشّر لكن لم يُثبَّت: فعّل للبوت صلاحية «تعديل الرسائل» في القناة.")
                    else -> showResult(R.id.actionResult, Tone.BAD, "❌ ${st.error}")
                }
                refresh()
            }
        }
    }

    /** يقرأ آخر 50 رسالة ويعرض تصنيفها محلياً في نافذة — بلا إرسال. */
    private fun runLast50() {
        if (!hasPerm(Manifest.permission.READ_SMS)) {
            requestPermissions(arrayOf(Manifest.permission.READ_SMS), REQ_READ_SMS); return
        }
        showResult(R.id.actionResult, Tone.INFO, "⏳ جارٍ قراءة آخر 50 رسالة…")
        thread {
            data class Row(val cat: Category, val sender: String, val body: String, val date: Long)
            val classifier = Classifier(settings.senders)
            val rows = mutableListOf<Row>()
            var total = 0
            try {
                contentResolver.query(
                    Telephony.Sms.Inbox.CONTENT_URI,
                    arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
                    null, null, Telephony.Sms.DEFAULT_SORT_ORDER,
                )?.use { cur ->
                    while (cur.moveToNext() && total < 50) {
                        total++
                        val sender = cur.getString(0) ?: ""
                        val body = cur.getString(1) ?: ""
                        val cat = classifier.classify(sender, body)
                        if (cat != Category.IGNORE) rows += Row(cat, sender, if (cat == Category.BLOCK_SECRET) "🔒 رمز محجوب" else body, cur.getLong(2))
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { showResult(R.id.actionResult, Tone.BAD, "❌ تعذّرت القراءة: ${e.javaClass.simpleName}") }
                return@thread
            }
            runOnUiThread {
                v<View>(R.id.actionResult).visibility = View.GONE
                val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
                val counts = rows.groupingBy { it.cat }.eachCount()
                content.addView(TextView(this).apply {
                    text = buildString {
                        append("فُحصت $total رسالة، منها ${rows.size} من جهات مالية:\n")
                        append(listOf(Category.CREDIT, Category.PENDING, Category.OTHER, Category.BLOCK_DEBIT, Category.BLOCK_SECRET)
                            .joinToString("  ") { "${it.emoji} ${counts[it] ?: 0}" })
                        append("\n(لم يُرسل شيء للقناة)")
                    }
                    textSize = 13f; setTextColor(color(R.color.text2))
                })
                rows.forEach { r ->
                    content.addView(LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        background = getDrawable(R.drawable.bg_row)
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
                        addView(TextView(context).apply {
                            text = "${r.cat.emoji} ${Senders.displayName(r.sender)} · ${r.cat.labelAr} · " +
                                (if (r.cat.sendable) "يُرسل" else "لا يُرسل")
                            setTypeface(null, Typeface.BOLD); textSize = 13f
                            setTextColor(color(if (r.cat.sendable) R.color.ok else R.color.text2))
                        })
                        addView(TextView(context).apply {
                            text = r.body; textSize = 13f; setTextColor(color(R.color.text)); setPadding(0, dp(4), 0, dp(2)); setTextIsSelectable(true)
                        })
                        addView(TextView(context).apply {
                            text = "${MessageFormatter.dayLabel(r.date, System.currentTimeMillis())} · ${MessageFormatter.formatClock(r.date)}"
                            textSize = 11f; setTextColor(color(R.color.text2))
                        })
                    })
                }
                AlertDialog.Builder(this)
                    .setTitle("🔍 اختبار آخر 50 رسالة")
                    .setView(ScrollView(this).apply { addView(content) })
                    .setPositiveButton("إغلاق", null)
                    .show()
            }
        }
    }

    // =====================================================================
    // التحديث من داخل التطبيق
    // =====================================================================
    private var updating = false

    private fun renderUpdateCard() {
        val r = Updater.knownUpdate(this)
        val card = v<View>(R.id.updateCard)
        if (r == null) { if (!updating) card.visibility = View.GONE; return }
        card.visibility = View.VISIBLE
        card.background = rounded(color(R.color.info_bg), 20f, color(R.color.info))
        v<TextView>(R.id.updateTitle).text = "🆕 تحديث متوفر: الإصدار ${r.versionName} (لديك ${Updater.installedVersion(this)})"
        v<TextView>(R.id.updateNotes).apply {
            text = r.notes.ifBlank { "تحسينات وإصلاحات." }
            visibility = View.VISIBLE
        }
        v<View>(R.id.btnUpdateNow).isEnabled = !updating
        if (!updating) Updater.installError(this)?.let { showResult(R.id.updateProgress, Tone.BAD, "❌ $it") }
    }

    private fun checkForUpdate(manual: Boolean) {
        if (manual) showResult(R.id.checkUpdateResult, Tone.INFO, "⏳ جارٍ التحقق…")
        thread {
            val res = Updater.check(this)
            runOnUiThread {
                when (res) {
                    is Updater.CheckResult.Available -> {
                        if (manual) showResult(R.id.checkUpdateResult, Tone.OK, "🆕 الإصدار ${res.release.versionName} متوفر — اضغط «تحديث الآن» في الرئيسية.")
                        renderUpdateCard()
                        if (manual) showTab(Tab.HOME)
                    }
                    Updater.CheckResult.UpToDate ->
                        if (manual) showResult(R.id.checkUpdateResult, Tone.OK, "✅ لديك أحدث إصدار (${Updater.installedVersion(this)}).")
                    is Updater.CheckResult.Failed ->
                        if (manual) showResult(R.id.checkUpdateResult, Tone.BAD, "❌ ${res.reason}")
                }
                Unit
            }
        }
    }

    private fun startUpdate(r: com.radar.hawalat.core.AppUpdate.Release) {
        if (updating) return
        if (!Updater.canInstall(this)) {
            confirm(
                "السماح بتثبيت التحديثات",
                "لأول مرة فقط: في الشاشة التالية فعّل «السماح من هذا المصدر» لرادار الحوالات، ثم ارجع واضغط «تحديث الآن» مرة أخرى.",
                "فتح الإعداد",
                onYes = { Updater.openInstallPermission(this) },
            )
            return
        }
        updating = true
        Updater.setInstallError(this, null)
        renderUpdateCard()
        showResult(R.id.updateProgress, Tone.INFO, "⬇️ جارٍ التنزيل… 0%")
        thread {
            try {
                runOnUiThread { v<ProgressBar>(R.id.updateBar).apply { visibility = View.VISIBLE; progress = 0 } }
                val apk = Updater.download(this, r) { pct ->
                    runOnUiThread {
                        v<ProgressBar>(R.id.updateBar).progress = pct
                        showResult(R.id.updateProgress, Tone.INFO, "⬇️ جارٍ التنزيل… $pct%")
                    }
                }
                runOnUiThread { showResult(R.id.updateProgress, Tone.OK, "✅ تم التنزيل والتحقق. أكّد التثبيت في نافذة أندرويد ← «تحديث».") }
                Updater.install(this, apk)
            } catch (e: Exception) {
                runOnUiThread { showResult(R.id.updateProgress, Tone.BAD, "❌ ${e.message ?: e.javaClass.simpleName}") }
            } finally {
                updating = false
                runOnUiThread { renderUpdateCard() }
            }
        }
    }

    // =====================================================================
    // إشعارات التطبيقات
    // =====================================================================
    private val iconCache = HashMap<String, android.graphics.drawable.Drawable?>()

    /**
     * صورة الجهة: أيقونة المحفظة من هوية المنصة، أو أيقونة التطبيق المثبّت (للإشعارات)،
     * وإلا رمز التصنيف داخل دائرة.
     */
    private fun avatarFor(name: String, notification: Boolean, category: Category): View {
        val icon = iconCache.getOrPut("$notification|$name") {
            WalletIcons.keyFor(name)?.let { key ->
                val id = resources.getIdentifier("wallet_$key", "drawable", packageName)
                if (id != 0) getDrawable(id) else null
            } ?: if (notification) {
                settings.notificationApps.firstOrNull { NotificationSource.appLabel(this, it) == name }
                    ?.let { pkg -> try { packageManager.getApplicationIcon(pkg) } catch (e: Exception) { null } }
            } else null
        }
        val size = dp(44)
        if (icon != null) return ImageView(this).apply {
            setImageDrawable(icon)
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(size, size)
            background = rounded(0xFFFFFFFF.toInt(), 999f)
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { o.setOval(0, 0, v.width, v.height) }
            }
        }
        val bg = when (category) { Category.CREDIT -> R.color.ok_bg; Category.PENDING -> R.color.info_bg; else -> R.color.warn_bg }
        return TextView(this).apply {
            text = category.emoji; textSize = 19f; gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(size, size)
            background = rounded(color(bg), 999f)
        }
    }

    private fun fadeIn(view: View, index: Int) {
        view.alpha = 0f; view.translationY = dp(10).toFloat()
        view.animate().alpha(1f).translationY(0f).setStartDelay((index * 35L).coerceAtMost(300)).setDuration(220).start()
    }

    /** يقترح التطبيقات التي وصلت منها إشعارات مؤخراً (الأسماء فقط) لإضافتها بضغطة. */
    private fun addFromRecentNotifications() {
        val selected = settings.notificationApps
        val recent = NotificationSource.diagnostics(this).recentPackages.filter { it !in selected && it != packageName }
        if (recent.isEmpty()) {
            info("لا توجد إشعارات حديثة", if (NotificationSource.hasAccess(this))
                "لم تصل إشعارات من تطبيقات أخرى بعد.\n\nاطلب من أحد تحويل مبلغ بسيط لك على المحفظة (مثل فلوسك)، ثم ارجع لهذه الشاشة."
            else "امنح صلاحية قراءة الإشعارات أولاً.")
            return
        }
        val labels = recent.map { NotificationSource.appLabel(this, it) }
        val chosen = BooleanArray(recent.size) { false }
        AlertDialog.Builder(this)
            .setTitle("تطبيقات أرسلت إشعارات مؤخراً")
            .setMultiChoiceItems(labels.toTypedArray(), chosen) { _, i, on -> chosen[i] = on }
            .setPositiveButton("إضافة") { _, _ ->
                val add = recent.filterIndexed { i, _ -> chosen[i] }
                if (add.isNotEmpty()) {
                    settings.notificationApps = selected + add
                    toast("أُضيف ${add.size} تطبيق ✓")
                    Heartbeat.runNow(this) { runOnUiThread { refresh() } }
                    refresh()
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun requestNotificationAccess() {
        confirm(
            "صلاحية قراءة الإشعارات",
            "في الشاشة التالية فعّل «رادار الحوالات».\n\n" +
                "التطبيق يقرأ فقط إشعارات تطبيقات البنوك والمحافظ التي تختارها، ويتجاهل غيرها فوراً.\n\n" +
                "إن ظهر «إعداد مقيّد»: معلومات التطبيق ← ⋮ ← «السماح بالإعدادات المقيّدة» ثم ارجع وفعّله.",
            "متابعة",
            onYes = {
                try { NotificationSource.openAccessSettings(this) } catch (e: Exception) { openAppInfo() }
            },
        )
    }

    private fun pickNotificationApps() {
        toast("جارٍ تحميل التطبيقات…")
        thread {
            val apps = NotificationSource.installedApps(this)
            runOnUiThread {
                if (apps.isEmpty()) { info("لا توجد تطبيقات", "لم يُعثر على تطبيقات مثبتة."); return@runOnUiThread }
                val selected = settings.notificationApps.toMutableSet()
                val labels = apps.map { (if (it.suggested) "⭐ " else "") + it.label }.toTypedArray()
                val checked = apps.map { it.pkg in selected }.toBooleanArray()
                AlertDialog.Builder(this)
                    .setTitle("اختر تطبيقات البنوك والمحافظ")
                    .setMultiChoiceItems(labels, checked) { _, i, on ->
                        if (on) selected += apps[i].pkg else selected -= apps[i].pkg
                    }
                    .setPositiveButton("حفظ") { _, _ ->
                        settings.notificationApps = selected
                        if (selected.isNotEmpty() && !NotificationSource.hasAccess(this)) requestNotificationAccess()
                        toast("تم اختيار ${selected.size} تطبيق")
                        Heartbeat.runNow(this) { runOnUiThread { refresh() } }
                        refresh()
                    }
                    .setNegativeButton("إلغاء", null)
                    .show()
            }
        }
    }

    private fun showNotificationSamples() {
        thread {
            val samples = Store.notificationSamples(this)
            runOnUiThread {
                val now = System.currentTimeMillis()
                val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
                content.addView(hint(
                    if (samples.isEmpty()) "لم يُلتقط أي إشعار بعد من التطبيقات المختارة.\n\nتأكد من منح الصلاحية واختيار التطبيقات، ثم انتظر إشعاراً جديداً."
                    else "آخر ${samples.size} إشعاراً من التطبيقات المختارة وكيف صُنّفت (محلي فقط).\nإن رأيت إيداعاً لم يُرسل، انسخ نصه وأرسله للمطوّر لضبط القواعد."
                ))
                samples.forEach { smp ->
                    content.addView(LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        background = getDrawable(R.drawable.bg_row)
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
                        addView(TextView(context).apply {
                            text = if (smp.note.isNotBlank()) "⚪ ${smp.app} · ${smp.note}"
                                else "${smp.category.emoji} ${smp.app} · ${smp.category.labelAr} · " + (if (smp.sent) "أُرسل ✅" else "لم يُرسل")
                            setTypeface(null, Typeface.BOLD); textSize = 13f
                            setTextColor(color(if (smp.sent) R.color.ok else R.color.text2))
                        })
                        addView(TextView(context).apply {
                            text = if (smp.category == Category.BLOCK_SECRET) "🔒 رمز محجوب" else smp.text
                            textSize = 13f; setTextColor(color(R.color.text)); setPadding(0, dp(4), 0, dp(2)); setTextIsSelectable(true)
                        })
                        addView(TextView(context).apply {
                            text = "${MessageFormatter.dayLabel(smp.at, now)} · ${MessageFormatter.formatClock(smp.at)}"
                            textSize = 11f; setTextColor(color(R.color.text2))
                        })
                    })
                }
                val b = AlertDialog.Builder(this)
                    .setTitle("🔍 آخر الإشعارات الملتقطة")
                    .setView(ScrollView(this).apply { addView(content) })
                    .setPositiveButton("إغلاق", null)
                if (samples.isNotEmpty()) b.setNeutralButton("مسح") { _, _ -> thread { Store.clearNotificationSamples(this) } }
                b.show()
            }
        }
    }

    // =====================================================================
    // صلاحيات وبطارية
    // =====================================================================
    private fun hasPerm(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun requestSms() = requestPermissions(arrayOf(Manifest.permission.RECEIVE_SMS), REQ_SMS)

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
        when (requestCode) {
            REQ_READ_SMS -> if (granted) runLast50() else toast("صلاحية قراءة الرسائل مرفوضة")
            REQ_SMS -> if (granted) {
                Heartbeat.runNow(this) { runOnUiThread { refresh() } }
            } else {
                confirm(
                    "صلاحية SMS محجوبة",
                    "أندرويد يحجب هذه الصلاحية عن التطبيقات المثبتة يدوياً.\n\n1) افتح معلومات التطبيق\n2) اضغط ⋮ أعلى الشاشة ← «السماح بالإعدادات المقيّدة»\n3) ارجع واضغط «منح صلاحية SMS»",
                    "فتح معلومات التطبيق",
                    onYes = { openAppInfo() },
                )
            }
        }
        refresh()
    }

    private fun isIgnoringBattery(): Boolean =
        getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

    private fun requestBatteryExemption() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun openAppInfo() =
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))

    // =====================================================================
    // أدوات واجهة
    // =====================================================================
    private enum class Tone { OK, WARN, BAD, INFO }

    private fun toneFg(t: Tone) = when (t) { Tone.OK -> R.color.ok; Tone.WARN -> R.color.warn; Tone.BAD -> R.color.bad; Tone.INFO -> R.color.info }
    private fun toneBg(t: Tone) = when (t) { Tone.OK -> R.color.ok_bg; Tone.WARN -> R.color.warn_bg; Tone.BAD -> R.color.bad_bg; Tone.INFO -> R.color.info_bg }

    private fun showResult(id: Int, tone: Tone, text: String) {
        v<TextView>(id).apply {
            visibility = View.VISIBLE
            this.text = text
            setTextColor(color(toneFg(tone)))
            background = rounded(color(toneBg(tone)), 10f)
        }
    }

    private fun explain(r: TelegramClient.Response): String = when {
        r.isNetworkError -> "لا يوجد اتصال بالإنترنت."
        r.httpCode == 401 || r.httpCode == 404 -> "التوكن غير صحيح."
        r.description.contains("chat not found", true) -> "القناة غير موجودة — تأكد من Chat ID وأن البوت مضاف إليها."
        r.description.contains("not enough rights", true) || r.description.contains("administrator", true) ->
            "البوت لا يملك صلاحية النشر في القناة."
        else -> r.description.ifBlank { "HTTP ${r.httpCode}" }
    }

    private fun hint(text: String) = TextView(this).apply {
        this.text = text; textSize = 13f; setTextColor(color(R.color.text2)); setPadding(0, dp(6), 0, dp(6))
    }

    private fun color(id: Int) = getColor(id)

    private fun dp(x: Int) = (x * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radiusDp: Float, strokeColor: Int = 0) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radiusDp * resources.displayMetrics.density
        if (strokeColor != 0) setStroke(dp(1), strokeColor)
    }

    private fun confirm(title: String, msg: String, yes: String, onYes: () -> Unit, onNo: (() -> Unit)? = null) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(msg)
            .setPositiveButton(yes) { _, _ -> onYes() }
            .setNegativeButton("إلغاء") { _, _ -> onNo?.invoke() }
            .setOnCancelListener { onNo?.invoke() }
            .show()
    }

    private fun info(title: String, msg: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(msg).setPositiveButton("حسناً", null).show()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun versionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
    } catch (e: Exception) { "?" }

    companion object {
        private const val REQ_SMS = 1
        private const val REQ_READ_SMS = 2
        private val TOKEN_RE = Regex("""^\d{5,15}:[A-Za-z0-9_-]{30,}$""")
        private val CHAT_RE = Regex("""^(-?\d{5,20}|@[A-Za-z0-9_]{5,})$""")

        private val VENDOR_HELP = """
            • شاومي / ريدمي / بوكو: الإعدادات ← التطبيقات ← رادار الحوالات ← «التشغيل التلقائي» ✔، و«توفير البطارية» ← «بلا قيود».
            • أوبو / ريلمي / ون بلس: معلومات التطبيق ← استخدام البطارية ← «السماح بالنشاط في الخلفية» و«السماح بالتشغيل التلقائي».
            • هواوي / هونر: الإعدادات ← البطارية ← تشغيل التطبيقات ← رادار الحوالات ← «إدارة يدوية» وفعّل الثلاثة.
            • سامسونج: معلومات التطبيق ← البطارية ← «بلا قيود»، وأخرجه من «التطبيقات الخاملة».
            • لا تُغلق التطبيق بالسحب من قائمة التطبيقات الأخيرة إن كان جهازك يوقف التطبيقات المغلقة.
            • اترك بيانات الجوال مفعّلة، وفعّل «التبديل لبيانات الجوال» عندما يكون الواي فاي بلا إنترنت.
        """.trimIndent()
    }
}
