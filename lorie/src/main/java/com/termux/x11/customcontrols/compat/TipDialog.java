package com.termux.x11.customcontrols.compat;

import android.app.Dialog;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.termux.x11.R;

/** Android-native replacement for YukariLauncher's TipDialog. */
public class TipDialog extends Dialog {
    public interface OnConfirmClickListener {
        void onConfirmClick(boolean checked);
    }

    public interface OnCancelClickListener {
        void onCancelClick();
    }

    private TipDialog(Context context, String title, String message, String confirmText,
                      String cancelText, String checkBoxText, boolean showCheckBox,
                      boolean showCancel, boolean showConfirm, boolean centerMessage,
                      OnConfirmClickListener confirmListener, OnCancelClickListener cancelListener) {
        super(context, R.style.ContentDialog);
        setContentView(buildView(context, title, message, confirmText, cancelText,
                checkBoxText, showCheckBox, showCancel, showConfirm, centerMessage,
                confirmListener, cancelListener));
    }

    private View buildView(Context context, String title, String message, String confirmText,
                           String cancelText, String checkBoxText, boolean showCheckBox,
                           boolean showCancel, boolean showConfirm, boolean centerMessage,
                           OnConfirmClickListener confirmListener, OnCancelClickListener cancelListener) {
        int pad = (int) context.getResources().getDimension(R.dimen.padding_heavy);
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        TextView titleView = new TextView(context);
        titleView.setTextAppearance(context, android.R.style.TextAppearance_Material_Title);
        if (title != null) titleView.setText(title);
        root.addView(titleView);

        TextView messageView = new TextView(context);
        if (message != null) messageView.setText(message);
        messageView.setGravity(centerMessage ? Gravity.CENTER_HORIZONTAL : Gravity.START);
        root.addView(messageView);

        final CheckBox[] checkBoxRef = new CheckBox[1];
        if (showCheckBox) {
            CheckBox checkBox = new CheckBox(context);
            if (checkBoxText != null) checkBox.setText(checkBoxText);
            root.addView(checkBox);
            checkBoxRef[0] = checkBox;
        }

        LinearLayout buttons = new LinearLayout(context);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.END);
        buttons.setPadding(0, pad, 0, 0);

        if (showCancel) {
            Button cancel = new Button(context);
            cancel.setText(cancelText != null ? cancelText : context.getString(R.string.generic_close));
            cancel.setOnClickListener(v -> {
                if (cancelListener != null) cancelListener.onCancelClick();
                dismiss();
            });
            buttons.addView(cancel);
        }

        if (showConfirm) {
            Button confirm = new Button(context);
            confirm.setText(confirmText != null ? confirmText : context.getString(R.string.generic_save));
            confirm.setOnClickListener(v -> {
                if (confirmListener != null) confirmListener.onConfirmClick(checkBoxRef[0] != null && checkBoxRef[0].isChecked());
                dismiss();
            });
            buttons.addView(confirm);
        }

        root.addView(buttons);
        return root;
    }

    public static class Builder {
        private final Context context;
        private String title;
        private String message;
        private String confirmText;
        private String cancelText;
        private String checkBoxText;
        private boolean showCheckBox;
        private boolean showCancel = true;
        private boolean showConfirm = true;
        private boolean centerMessage = true;
        private OnConfirmClickListener confirmListener;
        private OnCancelClickListener cancelListener;

        public Builder(Context context) {
            this.context = context;
        }

        public Builder setTitle(String title) { this.title = title; return this; }
        public Builder setTitle(int resId) { this.title = context.getString(resId); return this; }
        public Builder setMessage(String message) { this.message = message; return this; }
        public Builder setMessage(int resId) { this.message = context.getString(resId); return this; }
        public Builder setConfirm(String confirm) { this.confirmText = confirm; return this; }
        public Builder setConfirm(int resId) { this.confirmText = context.getString(resId); return this; }
        public Builder setCancel(String cancel) { this.cancelText = cancel; return this; }
        public Builder setCancel(int resId) { this.cancelText = context.getString(resId); return this; }
        public Builder setCheckBox(String text) { this.checkBoxText = text; return this; }
        public Builder setCheckBox(int resId) { this.checkBoxText = context.getString(resId); return this; }
        public Builder setShowCheckBox(boolean show) { this.showCheckBox = show; return this; }
        public Builder setShowCancel(boolean show) { this.showCancel = show; return this; }
        public Builder setShowConfirm(boolean show) { this.showConfirm = show; return this; }
        public Builder setCenterMessage(boolean center) { this.centerMessage = center; return this; }
        public Builder setConfirmClickListener(OnConfirmClickListener listener) { this.confirmListener = listener; return this; }
        public Builder setCancelClickListener(OnCancelClickListener listener) { this.cancelListener = listener; return this; }

        public TipDialog buildDialog() {
            return new TipDialog(context, title, message, confirmText, cancelText, checkBoxText,
                    showCheckBox, showCancel, showConfirm, centerMessage, confirmListener, cancelListener);
        }

        public void showDialog() {
            buildDialog().show();
        }
    }
}
