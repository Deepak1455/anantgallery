package com.anantgallery.anantgallery

import android.os.Bundle
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.anantgallery.anantgallery.databinding.DialogBottomSheetProBinding
import com.google.android.material.bottomsheet.BottomSheetDialogFragment

class AnantProBottomSheetFragment : BottomSheetDialogFragment() {

    private var _binding: DialogBottomSheetProBinding? = null
    private val binding get() = _binding!!

    private var selectedPlanName = "6 Months Plan"
    private var selectedAmount = 399

    var onPayClickedListener: ((planName: String, amountInRupees: Int) -> Unit)? = null

    companion object {
        const val TAG = "AnantProBottomSheetFragment"
        fun newInstance() = AnantProBottomSheetFragment()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = DialogBottomSheetProBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // Select 6 Months Plan (₹399) by default
        selectPlan(
            planName = "6 Months Plan",
            amount = 399,
            cardToHighlight = binding.cardPlan6Months
        )

        setupListeners()
        applyVfxAnimations()
    }

    private fun applyVfxAnimations() {
        // 120Hz Elastic Spring Physics on all cards & buttons
        AnimationUtils.applySpringTouchEffect(binding.cardPlan1Month)
        AnimationUtils.applySpringTouchEffect(binding.cardPlan3Months)
        AnimationUtils.applySpringTouchEffect(binding.cardPlan6Months)
        AnimationUtils.applySpringTouchEffect(binding.cardPlan1Year)
        AnimationUtils.applySpringTouchEffect(binding.btnContinueToPay)

        // Staggered Cascade Floating Entrance
        AnimationUtils.applyCascadeEntrance(binding.cardPlan1Month, 0)
        AnimationUtils.applyCascadeEntrance(binding.cardPlan3Months, 1)
        AnimationUtils.applyCascadeEntrance(binding.cardPlan6Months, 2)
        AnimationUtils.applyCascadeEntrance(binding.cardPlan1Year, 3)
        AnimationUtils.applyCascadeEntrance(binding.btnContinueToPay, 4)
    }

    private fun setupListeners() {
        binding.cardPlan1Month.setOnClickListener {
            selectPlan("1 Month Plan", 99, binding.cardPlan1Month)
        }

        binding.cardPlan3Months.setOnClickListener {
            selectPlan("3 Months Plan", 249, binding.cardPlan3Months)
        }

        binding.cardPlan6Months.setOnClickListener {
            selectPlan("6 Months Plan", 399, binding.cardPlan6Months)
        }

        binding.cardPlan1Year.setOnClickListener {
            selectPlan("1 Year Plan", 699, binding.cardPlan1Year)
        }

        binding.btnContinueToPay.setOnClickListener {
            dismiss()
            onPayClickedListener?.invoke(selectedPlanName, selectedAmount)
        }
    }

    private fun selectPlan(
        planName: String,
        amount: Int,
        cardToHighlight: View
    ) {
        selectedPlanName = planName
        selectedAmount = amount

        val primaryColor = getThemeColor(androidx.appcompat.R.attr.colorPrimary)
        val outlineColor = getThemeColor(com.google.android.material.R.attr.colorOutlineVariant)

        // Reset strokes for all cards
        binding.cardPlan1Month.strokeColor = outlineColor
        binding.cardPlan1Month.strokeWidth = dpToPx(1)

        binding.cardPlan3Months.strokeColor = outlineColor
        binding.cardPlan3Months.strokeWidth = dpToPx(1)

        binding.cardPlan6Months.strokeColor = outlineColor
        binding.cardPlan6Months.strokeWidth = dpToPx(1)

        binding.cardPlan1Year.strokeColor = outlineColor
        binding.cardPlan1Year.strokeWidth = dpToPx(1)

        // Highlight selected card
        when (cardToHighlight) {
            binding.cardPlan1Month -> {
                binding.cardPlan1Month.strokeColor = primaryColor
                binding.cardPlan1Month.strokeWidth = dpToPx(2)
            }
            binding.cardPlan3Months -> {
                binding.cardPlan3Months.strokeColor = primaryColor
                binding.cardPlan3Months.strokeWidth = dpToPx(2)
            }
            binding.cardPlan6Months -> {
                binding.cardPlan6Months.strokeColor = primaryColor
                binding.cardPlan6Months.strokeWidth = dpToPx(2)
            }
            binding.cardPlan1Year -> {
                binding.cardPlan1Year.strokeColor = primaryColor
                binding.cardPlan1Year.strokeWidth = dpToPx(2)
            }
        }

        binding.btnContinueToPay.text = getString(R.string.continue_to_pay, selectedAmount)
    }

    private fun getThemeColor(attrRes: Int): Int {
        val typedValue = TypedValue()
        requireContext().theme.resolveAttribute(attrRes, typedValue, true)
        return typedValue.data
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
