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

object KeyBindingLabels {
    fun actionLabel(context: android.content.Context, action: ImeAction): String = context.getString(
        when (action) {
            ImeAction.INSERT_SPACE -> R.string.binding_action_insert_space
            ImeAction.INSERT_NEWLINE -> R.string.binding_action_insert_newline
            ImeAction.QUICK_PUNCTUATION -> R.string.binding_action_quick_punctuation
            ImeAction.OPEN_SYMBOLS -> R.string.binding_action_open_symbols
            ImeAction.OPEN_EMOJI_RECENTS -> R.string.binding_action_open_emoji
            ImeAction.CYCLE_MODE -> R.string.binding_action_change_mode
            ImeAction.START_DICTATION_HOLD -> R.string.binding_action_hold_to_dictate
            ImeAction.NEXT_CANDIDATE -> R.string.binding_action_next_candidate
            ImeAction.PREVIOUS_CANDIDATE -> R.string.binding_action_previous_candidate
            ImeAction.COMMIT_CANDIDATE -> R.string.binding_action_commit_candidate
            ImeAction.MOVE_CURSOR_LEFT -> R.string.binding_action_move_cursor_left
            ImeAction.MOVE_CURSOR_RIGHT -> R.string.binding_action_move_cursor_right
            ImeAction.BACKSPACE -> R.string.binding_action_backspace
            ImeAction.DISMISS_OVERLAY -> R.string.binding_action_dismiss_overlay
        },
    )

    fun gestureLabel(context: android.content.Context, gesture: com.android.liteime.input.GestureType): String =
        context.getString(
            when (gesture) {
                com.android.liteime.input.GestureType.PRESS -> R.string.binding_gesture_press
                com.android.liteime.input.GestureType.LONG_PRESS -> R.string.binding_gesture_long_press
                com.android.liteime.input.GestureType.DOUBLE_PRESS -> R.string.binding_gesture_double_press
                com.android.liteime.input.GestureType.HOLD_RELEASE -> R.string.binding_gesture_hold_release
            },
        )
}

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
            actionTitle.text = KeyBindingLabels.actionLabel(itemView.context, action)
            bindingValue.text = binding?.let {
                "${describeKeyCode(it.trigger.keyCode)} / ${KeyBindingLabels.gestureLabel(itemView.context, it.trigger.gestureType)}"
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
            KeyCodes.DPAD_UP -> "D-pad Up"
            KeyCodes.DPAD_DOWN -> "D-pad Down"
            KeyCodes.DPAD_LEFT -> "D-pad L"
            KeyCodes.DPAD_RIGHT -> "D-pad R"
            KeyCodes.DPAD_CENTER -> "D-pad OK"
            KeyCodes.NUMPAD_ENTER -> "Pad Enter"
            KeyCodes.VOLUME_UP -> "Vol +"
            KeyCodes.VOLUME_DOWN -> "Vol -"
            else -> keyCode.toString()
        }

    }
}

