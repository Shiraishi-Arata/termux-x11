package com.termux.compositor.customcontrols.compat;

import android.content.Context;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.termux.compositor.R;
import com.termux.compositor.customcontrols.ControlInfoData;

/**
 * Dialog used by the ported editor to edit a layout's file name and metadata.
 * Android-native replacement for YukariLauncher's EditControlInfoDialog.
 */
public class EditControlInfoDialog extends ImmersiveDialog {
    private EditText fileNameEdit;
    private EditText nameEdit;
    private EditText versionEdit;
    private EditText authorEdit;
    private EditText descEdit;

    private String title;
    private OnConfirmClickListener listener;
    private final ControlInfoData controlInfoData;
    private TextView titleView;

    public interface OnConfirmClickListener {
        void onClick(String fileName, ControlInfoData controlInfoData);
    }

    public EditControlInfoDialog(Context context, boolean editFileName, String fileName,
                                 ControlInfoData controlInfoData) {
        super(context, R.style.ContentDialog);
        this.controlInfoData = controlInfoData != null ? controlInfoData : new ControlInfoData();
        setContentView(buildView(context));
        fileNameEdit.setEnabled(editFileName);
        if (fileName != null && !fileName.isEmpty() && !"null".equals(fileName)) {
            fileNameEdit.setText(fileName);
        }
        setValueIfNotNull(this.controlInfoData.name, nameEdit);
        setValueIfNotNull(this.controlInfoData.version, versionEdit);
        setValueIfNotNull(this.controlInfoData.author, authorEdit);
        setValueIfNotNull(this.controlInfoData.desc, descEdit);
        setCancelable(false);
    }

    private View buildView(Context context) {
        int pad = (int) context.getResources().getDimension(R.dimen.padding_heavy);
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        TextView titleView = new TextView(context);
        titleView.setTextAppearance(context, android.R.style.TextAppearance_Material_Title);
        titleView.setText(title != null ? title : context.getString(R.string.custom_control_title));
        root.addView(titleView);
        this.titleView = titleView;

        fileNameEdit = addField(context, root, "File name", "Required");
        nameEdit = addField(context, root, "Name", "Optional");
        versionEdit = addField(context, root, "Version", "Optional");
        authorEdit = addField(context, root, "Author", "Optional");
        descEdit = addField(context, root, "Description", "Optional");

        LinearLayout buttons = new LinearLayout(context);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.END);
        buttons.setPadding(0, pad, 0, 0);

        Button cancel = new Button(context);
        cancel.setText(R.string.generic_close);
        cancel.setOnClickListener(v -> dismiss());
        buttons.addView(cancel);

        Button confirm = new Button(context);
        confirm.setText(R.string.generic_save);
        confirm.setOnClickListener(v -> confirmClick());
        buttons.addView(confirm);

        root.addView(buttons);
        return root;
    }

    private EditText addField(Context context, LinearLayout root, String label, String hint) {
        TextView labelView = new TextView(context);
        labelView.setText(label);
        root.addView(labelView);

        EditText editText = new EditText(context);
        editText.setHint(hint);
        editText.setSingleLine(true);
        editText.setInputType(InputType.TYPE_CLASS_TEXT);
        root.addView(editText, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return editText;
    }

    private void confirmClick() {
        String fileNameText = fileNameEdit.getText().toString().trim();
        if (fileNameText.isEmpty()) {
            fileNameEdit.setError(getContext().getString(R.string.controls_load_failed));
            return;
        }
        controlInfoData.name = getValueOrDefault(nameEdit);
        controlInfoData.version = getValueOrDefault(versionEdit);
        controlInfoData.author = getValueOrDefault(authorEdit);
        controlInfoData.desc = getValueOrDefault(descEdit);
        if (listener != null) listener.onClick(fileNameText, controlInfoData);
    }

    private String getValueOrDefault(EditText editText) {
        String value = editText.getText().toString().trim();
        return value.isEmpty() ? "null" : value;
    }

    private void setValueIfNotNull(String value, EditText editText) {
        if (value != null && !value.isEmpty() && !"null".equals(value)) editText.setText(value);
    }

    public void setOnConfirmClickListener(OnConfirmClickListener listener) {
        this.listener = listener;
    }

    public EditText getFileNameEditBox() {
        return fileNameEdit;
    }

    public void setTitle(String title) {
        this.title = title;
        if (titleView != null) titleView.setText(title);
    }
}
