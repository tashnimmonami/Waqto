package com.tashnimmonami.waqto.ui

import android.app.DatePickerDialog
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckedTextView
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import com.tashnimmonami.waqto.R
import com.tashnimmonami.waqto.core.AccentColors
import com.tashnimmonami.waqto.databinding.RowSettingBinding
import com.tashnimmonami.waqto.databinding.ScreenContentBinding
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt

internal class Column(private val host: MainActivity) {
    private val views = ScreenContentBinding.inflate(host.layoutInflater)
    val body = views.body

    fun mount() = host.mount(views.root)

    fun heading(text: String) = text(text, R.style.Waqto_Text_Section, 16).apply { isAccessibilityHeading = true }
    fun copy(text: String) = text(text, R.style.Waqto_Text_Muted, 7).apply { setLineSpacing(host.dp(3).toFloat(), 1f) }
    fun metric(text: String) = text(text, R.style.Waqto_Text_Metric, 6)

    fun text(value: String, appearance: Int = R.style.Waqto_Text_Body, margin: Int = 0): TextView {
        return TextView(host).apply {
            setTextAppearance(appearance)
            text = value
            body.addView(this, fullWidth(margin))
        }
    }

    fun place(view: View, margin: Int = 0, height: Int = LinearLayout.LayoutParams.WRAP_CONTENT) {
        body.addView(view, fullWidth(margin).apply { this.height = height })
    }

    fun row(title: String, caption: String = "", action: () -> Unit): RowSettingBinding =
        rowView(title, caption).apply { root.setOnClickListener { action() } }

    fun toggle(title: String, caption: String, checked: Boolean, action: (Boolean) -> Unit): RowSettingBinding =
        rowView(title, caption).apply {
            chevron.isVisible = false
            toggle.isVisible = true
            toggle.isChecked = checked
            toggle.contentDescription = title
            toggle.setOnCheckedChangeListener { _, value -> action(value) }
            root.setOnClickListener { toggle.performClick() }
        }

    fun primary(label: String, action: () -> Unit): Button {
        val button = Button(host).apply {
            text = label
            isAllCaps = false
            minHeight = host.dp(50)
            background = GradientDrawable().apply {
                setColor(host.accent())
                cornerRadius = host.dp(13).toFloat()
            }
            setTextColor(AccentColors.readableOn(host.getColor(R.color.paper), host.accent()))
            setOnClickListener { action() }
        }
        body.addView(button, fullWidth(14))
        return button
    }

    fun secondary(label: String, action: () -> Unit): Button {
        val button = Button(host, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
            text = label
            isAllCaps = false
            minHeight = host.dp(48)
            setTextColor(host.accent())
            setOnClickListener { action() }
        }
        body.addView(button, fullWidth(4))
        return button
    }

    private fun rowView(title: String, caption: String): RowSettingBinding {
        val row = RowSettingBinding.inflate(host.layoutInflater, body, true)
        row.settingTitle.text = title
        row.settingCaption.text = caption
        row.settingCaption.isVisible = caption.isNotEmpty()
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        row.toggle.thumbTintList = ColorStateList(states, intArrayOf(host.accent(), host.getColor(R.color.muted)))
        row.toggle.trackTintList = ColorStateList(states, intArrayOf(
            androidx.core.graphics.ColorUtils.setAlphaComponent(host.accent(), 116), host.getColor(R.color.line),
        ))
        return row
    }

    private fun fullWidth(margin: Int) =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = host.dp(margin)
        }
}

internal fun MainActivity.dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

internal fun MainActivity.choose(title: String, choices: List<String>, selected: Int = -1, apply: (Int) -> Unit) {
    val checkedTint = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
        intArrayOf(accent(), getColor(R.color.muted)),
    )
    val rows = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_single_choice, choices) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            return (super.getView(position, convertView, parent) as CheckedTextView).apply {
                checkMarkTintList = checkedTint
            }
        }
    }
    AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(rows, selected) { dialog, which ->
        dialog.dismiss()
        apply(which)
    }.setNegativeButton("Cancel", null).show().also(::tintActions)
}

internal fun MainActivity.number(title: String, description: String, current: Int, bounds: IntRange, apply: (Int) -> Unit) {
    input(title, description, current.toString(), 5, true) { raw ->
        val value = raw.toIntOrNull()
        if (value == null || value !in bounds) "Enter a number from ${bounds.first} to ${bounds.last}."
        else {
            apply(value)
            null
        }
    }
}

internal fun MainActivity.input(
    title: String, description: String, current: String, limit: Int, numeric: Boolean = false,
    apply: (String) -> String?,
) {
    val edit = EditText(this).apply {
        inputType = if (numeric) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT
        contentDescription = title
        filters = arrayOf(InputFilter.LengthFilter(limit))
        setSingleLine(true)
        setText(current)
        selectAll()
    }
    tintInput(edit)
    val area = LinearLayout(this).apply {
        setPadding(dp(24), 0, dp(24), 0)
        addView(edit, LinearLayout.LayoutParams(-1, -2))
    }
    val dialog = AlertDialog.Builder(this).setTitle(title).setMessage(description).setView(area)
        .setNegativeButton("Cancel", null).setPositiveButton("Save", null).create()
    dialog.setOnShowListener {
        tintActions(dialog)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val error = apply(edit.text.toString().trim())
            if (error == null) dialog.dismiss() else edit.error = error
        }
    }
    dialog.show()
}

internal fun MainActivity.pickDate(initial: LocalDate, apply: (LocalDate) -> Unit) {
    val dialog = DatePickerDialog(this, { _, year, month, day -> apply(LocalDate.of(year, month + 1, day)) },
        initial.year, initial.monthValue - 1, initial.dayOfMonth)
    dialog.show()
    dialog.getButton(DatePickerDialog.BUTTON_POSITIVE)?.setTextColor(accent())
    dialog.getButton(DatePickerDialog.BUTTON_NEGATIVE)?.setTextColor(accent())
}

internal fun MainActivity.pickRange(current: DateRange? = null, allowAll: Boolean = false, apply: (DateRange?) -> Unit) {
    val today = model.calendar.value.today
    val presets = DateRange.presets(today)
    val extra = if (allowAll) listOf("Custom dates", "All history") else listOf("Custom dates")
    choose("Date range", presets.map(DateRange::label) + extra, presets.indexOf(current)) { selected ->
        when {
            selected < presets.size -> apply(presets[selected])
            selected == presets.size -> pickDate(current?.first ?: today.minusDays(6)) { from ->
                pickDate(maxOf(from, current?.last ?: today)) { to ->
                    if (to < from) message("Invalid date range", "The end date must be on or after the start date.")
                    else apply(DateRange("${shortDate(from)} – ${shortDate(to)}", from, to))
                }
            }
            else -> apply(null)
        }
    }
}

internal fun shortDate(day: LocalDate): String =
    day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
