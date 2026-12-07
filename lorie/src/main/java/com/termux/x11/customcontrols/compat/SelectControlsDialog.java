package com.termux.x11.customcontrols.compat;

import android.app.Dialog;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.TextView;

import com.termux.x11.R;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** Dialog listing control layouts, used for load / set-default. */
public class SelectControlsDialog extends Dialog {
    public interface SelectedListener {
        void onSelected(File file);
    }

    private final SelectedListener listener;
    private TextView titleView;

    public SelectControlsDialog(Context context, SelectedListener listener) {
        super(context, R.style.ContentDialog);
        this.listener = listener;
        setContentView(buildView(context));
    }

    private View buildView(Context context) {
        int pad = (int) context.getResources().getDimension(R.dimen.padding_heavy);
        ViewGroup root = new android.widget.LinearLayout(context);
        ((android.widget.LinearLayout) root).setOrientation(android.widget.LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        titleView = new TextView(context);
        titleView.setTextAppearance(context, android.R.style.TextAppearance_Material_Title);
        root.addView(titleView);

        ListView listView = new ListView(context);
        List<File> files = listLayouts();
        List<String> names = new ArrayList<>();
        for (File file : files) names.add(file.getName());
        ArrayAdapter<String> adapter = new ArrayAdapter<>(context,
                android.R.layout.simple_list_item_1, names);
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((AdapterView<?> parent, View view, int position, long id) -> {
            if (position >= 0 && position < files.size()) {
                if (listener != null) listener.onSelected(files.get(position));
            }
            dismiss();
        });
        root.addView(listView, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return root;
    }

    private List<File> listLayouts() {
        File dir = PathManager.getDir();
        File[] files = dir.listFiles((d, name) -> name.endsWith(".json"));
        List<File> result = new ArrayList<>();
        if (files != null) {
            result.addAll(Arrays.asList(files));
            result.sort(Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
        }
        return result;
    }

    public void setTitleText(int resId) {
        if (titleView != null) titleView.setText(resId);
    }

    public void setTitleText(String text) {
        if (titleView != null) titleView.setText(text);
    }
}
