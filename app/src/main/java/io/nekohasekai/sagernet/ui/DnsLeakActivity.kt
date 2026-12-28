package io.nekohasekai.sagernet.ui

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.*
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.google.android.material.progressindicator.CircularProgressIndicator
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.databinding.ActivityDnsLeakBinding
import io.nekohasekai.sagernet.ktx.animationsEnabled
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ui.DnsVerdictView.State
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import io.nekohasekai.sagernet.utils.Theme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.Inet6Address
import java.net.InetAddress
import java.util.Date

class DnsLeakActivity : ThemedActivity() {
    private lateinit var binding: ActivityDnsLeakBinding
    private lateinit var rows: List<Step>
    private lateinit var spin: ObjectAnimator
    private var testJob: Job? = null
    private val dark by lazy { Theme.usingNightMode(this) }
    private val accent by lazy { if (dark) 0xff4fdcc6.toInt() else 0xff00695c.toInt() }
    private val info by lazy { if (dark) 0xff87bcff.toInt() else 0xff135ba3.toInt() }
    private val muted by lazy { getColorAttr(android.R.attr.textColorSecondary) }
    private val errorColor by lazy { if (dark) 0xffff8178.toInt() else 0xffb3261e.toInt() }
    private val line by lazy { ColorUtils.setAlphaComponent(muted, 42) }
    private val nested by lazy { Theme.resolveNestedBoxBackground(this) }
    private val unavailable get() = getString(R.string.network_interfaces_unavailable)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDnsLeakBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        binding.back.setOnClickListener { finish() }
        binding.refresh.setOnClickListener { runTest() }
        for (button in listOf(binding.back, binding.refresh)) {
            button.background = box(nested, 21)
            button.setColorFilter(accent)
        }
        spin = ObjectAnimator.ofFloat(binding.refresh, View.ROTATION, 0f, 360f).apply {
            duration = 1000
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
        }
        binding.steps.background = box(Theme.resolveCardBackground(this), 24)
        rows = listOf(R.string.dns_check_egress, R.string.dns_check_resolver,
            R.string.dns_check_fake, R.string.dns_check_system).mapIndexed { index, title ->
            Step(index, getString(title))
        }
        runTest()
    }

    override fun onDestroy() {
        spin.cancel()
        super.onDestroy()
    }

    private fun box(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp2px(radius).toFloat()
        setStroke(1, line)
    }

    private fun label(size: Float, bold: Boolean = false) = TextView(this).apply {
        textSize = size
        if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD) else setTextColor(muted)
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun horizontal() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun flexible() = LinearLayout.LayoutParams(0, -2, 1f)

    private inner class Step(val index: Int, val title: String) {
        val head = horizontal()
        val mark = label(13f, true).apply { gravity = Gravity.CENTER }
        val spinner = CircularProgressIndicator(this@DnsLeakActivity).apply {
            trackThickness = dp2px(3)
            indicatorSize = dp2px(26)
            indicatorInset = 0
            setIndicatorColor(info)
            isIndeterminate = true
        }
        val summary = label(12.5f)
        val arrow = ImageView(this@DnsLeakActivity).apply {
            setImageResource(R.drawable.ic_baseline_expand_more_24)
            setColorFilter(muted)
        }
        val body = column().apply { setPadding(dp2px(14), 0, dp2px(14), dp2px(12)) }

        init {
            if (index > 0) binding.steps.addView(View(this@DnsLeakActivity).apply { setBackgroundColor(line) }, -1, 1)
            head.minimumHeight = dp2px(64)
            head.setPadding(dp2px(14), dp2px(10), dp2px(14), dp2px(10))
            head.addView(FrameLayout(this@DnsLeakActivity).apply {
                addView(mark, -1, -1)
                addView(spinner, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            }, dp2px(36), dp2px(36))
            head.addView(column().apply {
                setPadding(dp2px(12), 0, dp2px(12), 0)
                addView(label(15f, true).apply { text = title })
                addView(summary)
            }, flexible())
            head.addView(arrow, dp2px(18), dp2px(18))
            binding.steps.addView(head)
            binding.steps.addView(body)
            head.setOnClickListener {
                body.isVisible = !body.isVisible
                val rotation = if (body.isVisible) 180f else 0f
                if (animationsEnabled()) {
                    arrow.animate().rotation(rotation).setDuration(150).start()
                    if (body.isVisible) {
                        body.alpha = 0f
                        body.animate().alpha(1f).setDuration(130).start()
                    }
                } else arrow.rotation = rotation
            }
        }

        fun reset() {
            body.animate().cancel()
            body.alpha = 1f
            body.removeAllViews()
            body.isVisible = false
            arrow.animate().cancel()
            arrow.rotation = 0f
            arrow.isVisible = false
            head.isEnabled = false
            spinner.isVisible = true
            mark.text = ""
            mark.background = box(nested, 18)
            mark.setTextColor(muted)
            summary.setText(R.string.dns_check_wait)
        }

        fun finishStep(text: String, passed: Boolean?) {
            spinner.isVisible = false
            summary.text = text
            val color = when (passed) { true -> accent; false -> errorColor; null -> info }
            mark.background = box(color, 18)
            mark.setTextColor(if (ColorUtils.calculateLuminance(color) > 0.4) 0xff00201c.toInt() else -1)
            mark.text = when (passed) { true -> "✓"; false -> "✕"; null -> "i" }
            head.isEnabled = body.childCount > 0
            arrow.isVisible = head.isEnabled
            updateProgress()
        }

        fun detail(key: String, value: String, color: Int? = null) {
            body.addView(horizontal().apply {
                setPadding(0, dp2px(7), 0, dp2px(7))
                addView(label(13f).apply { text = key }, flexible())
                addView(label(13f).apply {
                    text = value
                    gravity = Gravity.END
                    setTextColor(color ?: getColorAttr(android.R.attr.textColorPrimary))
                    setTextIsSelectable(true)
                }, flexible())
            })
        }

        fun address(exit: DnsLeakProbe.Exit?, warning: Boolean = false) {
            if (exit == null) {
                finishStep(unavailable, null)
                return
            }
            body.addView(horizontal().apply {
                addView(column().apply {
                    addView(label(19f, true).apply { text = exit.ip })
                    if (exit.note.isNotBlank()) addView(label(12.5f).apply { text = exit.note })
                }, flexible())
                addView(ImageButton(context).apply {
                    background = box(nested, 14)
                    setImageResource(R.drawable.ic_content_copy)
                    setColorFilter(accent)
                    contentDescription = getString(R.string.action_copy)
                    setOnClickListener {
                        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText(title, exit.ip))
                        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, R.string.network_interfaces_copied, Toast.LENGTH_SHORT).show()
                    }
                }, dp2px(42), dp2px(42))
            })
            finishStep(listOf(exit.ip, exit.note).filter { it.isNotBlank() }.joinToString(" · "), !warning)
        }
    }

    private fun updateProgress() {
        val pending = rows.filter { it.spinner.isVisible }
        val percent = (rows.size - pending.size) * 100 / rows.size
        binding.orb.show(State.RUNNING, info, percent)
        pending.firstOrNull()?.let { binding.note.text = getString(R.string.dns_check_checking, it.title) }
    }

    private fun runTest(reloading: Boolean = false) {
        if (testJob?.isActive == true) return
        binding.scrollDnsLeak.scrollTo(0, 0)
        binding.refresh.isEnabled = false
        binding.refresh.alpha = 0.35f
        if (animationsEnabled()) spin.start()
        binding.verdict.setText(R.string.dns_check_testing)
        binding.verdict.setTextColor(getColorAttr(android.R.attr.textColorPrimary))
        binding.lastTest.text = ""
        rows.forEach { it.reset() }
        updateProgress()
        testJob = lifecycleScope.launch {
            try {
                if (reloading) {
                    delay(1000)
                    for (attempt in 1..20) {
                        if (DataStore.serviceState.connected) break
                        delay(300)
                    }
                }
                measureDns()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                rows.filter { !it.head.isEnabled }.forEach { it.finishStep(unavailable, null) }
                verdict(State.UNKNOWN, R.string.dns_check_unknown, R.string.dns_check_unknown_note)
            } finally {
                spin.cancel()
                binding.refresh.rotation = 0f
                binding.refresh.alpha = 1f
                binding.refresh.isEnabled = true
            }
        }
    }

    private fun addFakeIpAction() {
        val action = horizontal()
        action.addView(label(12.5f).apply {
            setText(if (DataStore.serviceState.connected) R.string.dns_check_hint else R.string.dns_check_next)
        }, flexible())
        action.addView(MaterialButton(this).apply {
            setText(R.string.dns_check_enable)
            textSize = 13f
            minimumWidth = 0
            minWidth = 0
            setPaddingRelative(dp2px(16), 0, dp2px(16), 0)
            backgroundTintList = ColorStateList.valueOf(accent)
            setTextColor(if (dark) 0xff00201c.toInt() else -1)
            setOnClickListener {
                isEnabled = false
                val reload = DataStore.serviceState.connected
                DataStore.fakedns = true
                if (reload) {
                    SagerNet.reloadService()
                    runTest(reloading = true)
                } else {
                    action.isVisible = false
                    showUserMessage(context, R.string.dns_check_next, Toast.LENGTH_SHORT)
                }
            }
        }, LinearLayout.LayoutParams(-2, dp2px(46)).apply { marginStart = dp2px(8) })
        rows[2].body.addView(action)
    }

    private suspend fun measureDns() = coroutineScope {
        val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val probe = withContext(Dispatchers.IO) { DnsLeakProbe(manager) }
        val exitTask = async {
            val result = withContext(Dispatchers.IO) { probe.egress() }
            rows[0].address(result)
            result
        }
        val resolverTask = async {
            val result = withContext(Dispatchers.IO) { probe.resolver() }
            val matches = result != null && InetAddress.getByName(result.ip) in probe.physical
            rows[1].address(result, probe.connected && matches)
            result to matches
        }
        val servers = probe.link?.dnsServers.orEmpty()
        val iface = probe.link?.interfaceName
        val primary = servers.firstOrNull()?.hostAddress?.substringBefore('%') ?: unavailable
        val dot = when {
            Build.VERSION.SDK_INT < 28 || probe.link == null -> unavailable
            probe.privateDns -> probe.link.privateDnsServerName ?: getString(R.string.dns_leak_auto)
            else -> getString(R.string.dns_check_off)
        }
        for (server in servers) {
            val key = if (server is Inet6Address) "IPv6 DNS" else getString(R.string.dns_check_dns)
            rows[3].detail(key, server.hostAddress ?: unavailable)
        }
        rows[3].detail(getString(R.string.dns_check_private), dot)
        val network = if (iface == null) primary else "$primary ($iface)"
        rows[3].finishStep("$network · DoT $dot", if (servers.isEmpty()) null else true)
        val samples = withContext(Dispatchers.IO) { probe.samples() }
        val count = samples.count { it.intercepted }
        val complete = samples.all { it.ip != null }
        samples.forEach {
            rows[2].detail(it.domain, it.ip ?: unavailable, if (it.intercepted) accent else muted)
        }
        val summary = when {
            count == samples.size -> getString(R.string.dns_check_active)
            count > 0 -> getString(R.string.dns_check_partial, count)
            complete -> getString(R.string.dns_check_off)
            else -> unavailable
        }
        rows[2].finishStep(summary, if (count == samples.size) true else null)
        val exit = exitTask.await()
        val (resolver, match) = resolverTask.await()
        val changed = withContext(Dispatchers.IO) { probe.changed() }
        if (!changed && !DataStore.fakedns && count == 0) addFakeIpAction()
        when {
            changed -> verdict(State.UNKNOWN, R.string.dns_check_unknown, R.string.dns_check_changed)
            probe.link == null -> verdict(State.UNKNOWN, R.string.dns_check_unknown, R.string.dns_check_unknown_note)
            !probe.connected -> verdict(State.DIRECT, R.string.dns_check_direct, R.string.dns_leak_rec_direct)
            match -> verdict(State.RISK, R.string.dns_check_risk, R.string.dns_check_risk_note)
            exit == null || resolver == null || !complete || probe.physical.isEmpty() || servers.isEmpty() ->
                verdict(State.UNKNOWN, R.string.dns_check_unknown, R.string.dns_check_unknown_note)
            count == samples.size -> verdict(State.CLEAR, R.string.dns_check_safe, R.string.dns_check_safe_note)
            else -> verdict(State.UNMATCHED, R.string.dns_check_unmatched, R.string.dns_check_unmatched_note)
        }
    }

    private fun verdict(state: State, title: Int, description: Int) {
        val color = when (state) {
            State.RISK -> errorColor
            State.UNKNOWN -> if (dark) 0xffffc260.toInt() else 0xff8a5000.toInt()
            State.UNMATCHED -> if (dark) 0xffc5a7ff.toInt() else 0xff6840a4.toInt()
            State.DIRECT -> info
            else -> accent
        }
        binding.orb.show(state, color)
        binding.verdict.setTextColor(color)
        binding.verdict.setText(title)
        binding.note.setText(description)
        val time = android.text.format.DateFormat.getTimeFormat(this).format(Date())
        binding.lastTest.text = getString(R.string.dns_check_last, time)
    }
}
