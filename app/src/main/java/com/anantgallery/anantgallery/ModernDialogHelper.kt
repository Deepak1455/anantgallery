package com.anantgallery.anantgallery

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.annotation.DrawableRes
import com.anantgallery.anantgallery.databinding.DialogModernConfirmBinding
import com.anantgallery.anantgallery.databinding.DialogModernInputBinding

object ModernDialogHelper {

    fun showInputDialog(
        context: Context,
        title: String,
        message: String? = null,
        hint: String = "Enter value",
        prefillValue: String = "",
        inputType: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS,
        maxLength: Int = 100,
        @DrawableRes iconRes: Int = R.drawable.ic_edit,
        confirmButtonText: String = "Save",
        onConfirm: (String) -> Unit
    ) {
        val binding = DialogModernInputBinding.inflate(LayoutInflater.from(context))
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(binding.root)

        // Set transparent window background and fixed 88% width
        dialog.window?.let { window ->
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val metrics = context.resources.displayMetrics
            val width = (metrics.widthPixels * 0.88).toInt()
            window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        binding.cardDialogRoot.clipToOutline = true

        // Apply Dark CardBoard High-Contrast Input Styling
        binding.cardDialogRoot.setCardBackgroundColor(Color.parseColor("#111B27"))
        binding.cardDialogRoot.strokeColor = Color.parseColor("#223244")
        binding.cardIconBadge.setCardBackgroundColor(Color.parseColor("#206366F1"))
        binding.imgDialogIcon.setImageResource(iconRes)
        binding.imgDialogIcon.setColorFilter(Color.parseColor("#6366F1"))
        binding.txtDialogTitle.text = title
        binding.txtDialogTitle.setTextColor(Color.WHITE)

        if (!message.isNullOrEmpty()) {
            binding.txtDialogMessage.text = message
            binding.txtDialogMessage.setTextColor(Color.parseColor("#94A3B8"))
            binding.txtDialogMessage.visibility = View.VISIBLE
        } else {
            binding.txtDialogMessage.visibility = View.GONE
        }

        val strokeColors = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
            intArrayOf(Color.parseColor("#7C3AED"), Color.parseColor("#334155"))
        )
        binding.inputLayoutDialog.setBoxStrokeColorStateList(strokeColors)
        binding.inputLayoutDialog.hintTextColor = ColorStateList.valueOf(Color.parseColor("#A78BFA"))
        binding.inputLayoutDialog.boxBackgroundColor = Color.parseColor("#182433")
        binding.inputLayoutDialog.hint = hint

        binding.edtDialogInput.setTextColor(Color.WHITE)
        binding.edtDialogInput.setHintTextColor(Color.parseColor("#64748B"))
        binding.edtDialogInput.inputType = inputType
        binding.edtDialogInput.setText(prefillValue)
        if (prefillValue.isNotEmpty()) {
            binding.edtDialogInput.setSelection(prefillValue.length)
        }

        if (maxLength > 0) {
            binding.edtDialogInput.filters = arrayOf(InputFilter.LengthFilter(maxLength))
        }

        // Clear error as user types
        binding.edtDialogInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (!s.isNullOrBlank()) {
                    binding.inputLayoutDialog.error = null
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        // Special 4-Digit PIN Styling if inputType is numberPassword & length is 4
        if (maxLength == 4 && (inputType and InputType.TYPE_CLASS_NUMBER) != 0) {
            binding.edtDialogInput.textAlignment = View.TEXT_ALIGNMENT_CENTER
            binding.edtDialogInput.letterSpacing = 0.3f
        }

        // Handle IME_ACTION_DONE to save immediately
        binding.edtDialogInput.imeOptions = EditorInfo.IME_ACTION_DONE
        binding.edtDialogInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                val text = binding.edtDialogInput.text?.toString()?.trim() ?: ""
                if (text.isNotBlank()) {
                    binding.inputLayoutDialog.error = null
                    dialog.dismiss()
                    onConfirm(text)
                } else {
                    binding.inputLayoutDialog.error = "Field cannot be empty"
                }
                true
            } else false
        }

        binding.btnDialogConfirm.text = confirmButtonText
        binding.btnDialogConfirm.setBackgroundColor(Color.parseColor("#10B981"))
        binding.btnDialogConfirm.setTextColor(Color.WHITE)

        binding.btnDialogConfirm.setOnClickListener {
            val text = binding.edtDialogInput.text?.toString()?.trim() ?: ""
            if (text.isNotBlank()) {
                binding.inputLayoutDialog.error = null
                dialog.dismiss()
                onConfirm(text)
            } else {
                binding.inputLayoutDialog.error = "Field cannot be empty"
            }
        }

        binding.btnDialogCancel.setTextColor(Color.parseColor("#94A3B8"))
        binding.btnDialogCancel.strokeColor = ColorStateList.valueOf(Color.parseColor("#2A3B4E"))
        binding.btnDialogCancel.setOnClickListener {
            dialog.dismiss()
        }

        // Auto-focus and open soft keyboard automatically on show
        dialog.setOnShowListener {
            binding.edtDialogInput.requestFocus()
            if (prefillValue.isNotEmpty()) {
                binding.edtDialogInput.setSelection(prefillValue.length)
            }
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(binding.edtDialogInput, InputMethodManager.SHOW_IMPLICIT)
        }

        animateDialogEntrance(binding.cardDialogRoot)
        dialog.show()
    }

    fun showConfirmDialog(
        context: Context,
        title: String,
        message: String,
        @DrawableRes iconRes: Int = R.drawable.ic_warning,
        isDangerous: Boolean = false,
        confirmButtonText: String = "Confirm",
        cancelButtonText: String = "Cancel",
        onConfirm: () -> Unit
    ) {
        val binding = DialogModernConfirmBinding.inflate(LayoutInflater.from(context))
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(binding.root)

        // Set transparent window background and fixed 88% width
        dialog.window?.let { window ->
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val metrics = context.resources.displayMetrics
            val width = (metrics.widthPixels * 0.88).toInt()
            window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        binding.cardDialogRoot.clipToOutline = true

        binding.imgDialogIcon.setImageResource(iconRes)
        binding.txtDialogTitle.text = title
        binding.txtDialogMessage.text = message

        // Apply Dark CardBoard Theme explicitly
        binding.cardDialogRoot.setCardBackgroundColor(Color.parseColor("#111B27"))
        binding.cardDialogRoot.strokeColor = Color.parseColor("#223244")
        binding.txtDialogTitle.setTextColor(Color.WHITE)
        binding.txtDialogMessage.setTextColor(Color.parseColor("#94A3B8"))

        if (isDangerous) {
            binding.cardIconBadge.setCardBackgroundColor(Color.parseColor("#2B161C"))
            binding.imgDialogIcon.setColorFilter(Color.parseColor("#EF4444"))
            binding.btnDialogConfirm.setBackgroundColor(Color.parseColor("#EF4444"))
            binding.btnDialogConfirm.setTextColor(Color.WHITE)
        } else {
            binding.cardIconBadge.setCardBackgroundColor(Color.parseColor("#122822"))
            binding.imgDialogIcon.setColorFilter(Color.parseColor("#10B981"))
            binding.btnDialogConfirm.setBackgroundColor(Color.parseColor("#10B981"))
            binding.btnDialogConfirm.setTextColor(Color.WHITE)
        }

        binding.btnDialogCancel.setTextColor(Color.parseColor("#94A3B8"))
        binding.btnDialogCancel.strokeColor = ColorStateList.valueOf(Color.parseColor("#2A3B4E"))

        binding.btnDialogConfirm.text = confirmButtonText
        binding.btnDialogCancel.text = cancelButtonText

        binding.btnDialogConfirm.setOnClickListener {
            dialog.dismiss()
            onConfirm()
        }

        binding.btnDialogCancel.setOnClickListener {
            dialog.dismiss()
        }

        animateDialogEntrance(binding.cardDialogRoot)
        dialog.show()
    }

    private fun animateDialogEntrance(view: View) {
        view.alpha = 0f
        view.scaleX = 0.82f
        view.scaleY = 0.82f
        view.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(300)
            .setInterpolator(OvershootInterpolator(1.25f))
            .start()
    }
}
