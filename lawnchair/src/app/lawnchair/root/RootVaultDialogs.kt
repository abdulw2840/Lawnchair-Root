package app.lawnchair.root

import android.app.AlertDialog
import android.content.Context
import android.text.InputFilter
import android.text.InputType
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import com.android.launcher3.R

object RootVaultDialogs {

    fun showSetPinAndHideDialog(
        context: Context,
        onPinConfirmed: (String) -> Unit,
    ) {
        val input = createPinInput(context, context.getString(R.string.set_hidden_pin_hint))
        val container = wrapInput(context, input)

        val dialog = AlertDialog.Builder(context)
            .setTitle(R.string.set_hidden_pin_title)
            .setMessage(R.string.set_hidden_pin_message)
            .setView(container)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.set_hidden_pin_confirm, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val pin = input.text?.toString()?.trim().orEmpty()
                if (pin.length in 4..6 && pin.all { it.isDigit() }) {
                    dialog.dismiss()
                    onPinConfirmed(pin)
                } else {
                    Toast.makeText(context, R.string.invalid_hidden_pin, Toast.LENGTH_SHORT).show()
                }
            }
        }
        dialog.show()
    }

    fun showEnterPinDialog(
        context: Context,
        expectedPin: String,
        onUnlocked: () -> Unit,
    ) {
        val input = createPinInput(context, context.getString(R.string.enter_hidden_pin_hint))
        val container = wrapInput(context, input)

        val dialog = AlertDialog.Builder(context)
            .setTitle(R.string.enter_hidden_pin_title)
            .setView(container)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.unlock_action, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val entered = input.text?.toString()?.trim().orEmpty()
                if (entered == expectedPin) {
                    dialog.dismiss()
                    onUnlocked()
                } else {
                    input.setText("")
                    Toast.makeText(context, R.string.incorrect_hidden_pin, Toast.LENGTH_SHORT).show()
                }
            }
        }
        dialog.show()
    }

    private fun createPinInput(context: Context, hint: String): EditText {
        return EditText(context).apply {
            this.hint = hint
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters = arrayOf(InputFilter.LengthFilter(6))
            isSingleLine = true
        }
    }

    private fun wrapInput(context: Context, editText: EditText): FrameLayout {
        val horizontalMargin = (24 * context.resources.displayMetrics.density).toInt()
        val topMargin = (8 * context.resources.displayMetrics.density).toInt()
        return FrameLayout(context).apply {
            addView(
                editText,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    setMargins(horizontalMargin, topMargin, horizontalMargin, 0)
                },
            )
        }
    }
}
