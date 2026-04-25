package com.android.liteime.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.android.liteime.R
import com.android.liteime.input.KeyBinding
import com.android.liteime.input.KeyCodes
import com.android.liteime.input.KeymapProfile
import com.android.liteime.input.ImeAction

class KeyBindingAdapter(
    private val onClick: (ImeAction) -> Unit,
) : RecyclerView.Adapter<KeyBindingAdapter.BindingViewHolder>() {
    private var keymap: KeymapProfile? = null

    fun submit(keymap: KeymapProfile) {
        this.keymap = keymap
        notifyItemRangeChanged(0, itemCount)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): BindingViewHolder =
        BindingViewHolder(
            parent = parent,
            onClick = onClick,
        )

    override fun getItemCount(): Int = ImeAction.values().size

    override fun onBindViewHolder(holder: BindingViewHolder, position: Int) {
        val action = ImeAction.values()[position]
        val binding = keymap?.bindings?.firstOrNull { it.action == action }
        holder.bind(action, binding)
    }

    class BindingViewHolder(
        parent: ViewGroup,
        private val onClick: (ImeAction) -> Unit,
    ) : RecyclerView.ViewHolder(
        LayoutInflater.from(parent.context).inflate(R.layout.item_binding, parent, false),
    ) {
        private val actionTitle = itemView.findViewById<TextView>(R.id.bindingAction)
        private val bindingValue = itemView.findViewById<TextView>(R.id.bindingValue)

        fun bind(action: ImeAction, binding: KeyBinding?) {
            actionTitle.text = action.name.replace('_', ' ').lowercase().replaceFirstChar(Char::uppercase)
            bindingValue.text = binding?.let {
                "${describeKeyCode(it.trigger.keyCode)} / ${describeGesture(it.trigger.gestureType)}"
            } ?: itemView.context.getString(R.string.binding_unassigned)
            itemView.setOnClickListener { onClick(action) }
        }

        private fun describeKeyCode(keyCode: Int): String = when (keyCode) {
            KeyCodes.KEY_0 -> "0"
            KeyCodes.KEY_1 -> "1"
            KeyCodes.STAR -> "*"
            KeyCodes.POUND -> "#"
            KeyCodes.CALL -> "Call"
            KeyCodes.ENTER -> "Enter"
            KeyCodes.DEL -> "Del"
            KeyCodes.BACK -> "Back"
            KeyCodes.SOFT_LEFT -> "Soft L"
            KeyCodes.SOFT_RIGHT -> "Soft R"
            KeyCodes.DPAD_LEFT -> "D-pad L"
            KeyCodes.DPAD_RIGHT -> "D-pad R"
            KeyCodes.DPAD_CENTER -> "D-pad OK"
            KeyCodes.NUMPAD_ENTER -> "Pad Enter"
            KeyCodes.VOLUME_UP -> "Vol +"
            KeyCodes.VOLUME_DOWN -> "Vol -"
            else -> keyCode.toString()
        }

        private fun describeGesture(gestureType: com.android.liteime.input.GestureType): String = when (gestureType) {
            com.android.liteime.input.GestureType.PRESS -> "Press"
            com.android.liteime.input.GestureType.LONG_PRESS -> "Long press"
            com.android.liteime.input.GestureType.DOUBLE_PRESS -> "Double press"
            com.android.liteime.input.GestureType.HOLD_RELEASE -> "Release"
        }
    }
}
