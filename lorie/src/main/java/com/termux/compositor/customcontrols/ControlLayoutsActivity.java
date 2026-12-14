package com.termux.compositor.customcontrols;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.termux.compositor.R;
import com.termux.compositor.customcontrols.compat.AllSettings;
import com.termux.compositor.customcontrols.compat.ContextExecutor;
import com.termux.compositor.customcontrols.compat.EditControlInfoDialog;
import com.termux.compositor.customcontrols.compat.PathManager;
import com.termux.compositor.customcontrols.compat.TipDialog;
import com.termux.compositor.customcontrols.compat.Tools;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Manager for Zalith/Yukari style control layout files.
 * Lists the layouts stored in {@link PathManager#DIR_CTRLMAP_PATH}, lets the
 * user import / create / edit / rename / share / delete them and pick the
 * default layout used by the in-game overlay.
 */
public class ControlLayoutsActivity extends AppCompatActivity {

    public static final String BUNDLE_SELECT_CONTROL = "bundle_select_control";

    private final List<File> allFiles = new ArrayList<>();
    private final List<File> shownFiles = new ArrayList<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private RecyclerView recyclerView;
    private TextView nothingText;
    private EditText searchInput;
    private ControlAdapter adapter;

    private boolean mSelectControl = false;
    private boolean mSearchVisible = false;
    private ActivityResultLauncher<String[]> importLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Tools.hideSystemUI(this);
        initCompat();

        setContentView(R.layout.activity_control_layouts);

        parseBundle();

        recyclerView = findViewById(R.id.recycler_view);
        nothingText = findViewById(R.id.nothing_text);
        searchInput = findViewById(R.id.search_input);

        adapter = new ControlAdapter();
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        recyclerView.setAdapter(adapter);

        findViewById(R.id.bt_back).setOnClickListener(v -> finish());
        findViewById(R.id.bt_import).setOnClickListener(v -> startImport());
        findViewById(R.id.bt_new).setOnClickListener(v -> showCreateDialog());
        findViewById(R.id.bt_search).setOnClickListener(v -> toggleSearch());
        findViewById(R.id.bt_refresh).setOnClickListener(v -> refresh());

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                applyFilter(s.toString());
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });

        importLauncher = registerForActivityResult(
                new ActivityResultContracts.OpenDocument(),
                uri -> {
                    if (uri != null) importLayout(uri);
                });

        // Show the shipped/imported layouts straight away instead of waiting for
        // the user to hit refresh.
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        Tools.hideSystemUI(this);
        // Pick up layouts created, renamed or deleted in the editor.
        refresh();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdown();
    }

    private void initCompat() {
        ContextExecutor.setContext(this);
        AllSettings.init(this);
        PathManager.init(this);
        Tools.initMetrics(this);
        AllSettings.prefsHolder.prefs = androidx.preference.PreferenceManager
                .getDefaultSharedPreferences(getApplicationContext());
    }

    private void parseBundle() {
        Bundle bundle = getIntent().getExtras();
        if (bundle != null) {
            mSelectControl = bundle.getBoolean(BUNDLE_SELECT_CONTROL, false);
        }
    }

    // ------------------------------------------------------------------ list

    private void refresh() {
        File dir = PathManager.getDir();
        File[] files = dir.listFiles((d, name) -> name.toLowerCase(Locale.ROOT).endsWith(".json"));
        allFiles.clear();
        if (files != null) {
            allFiles.addAll(Arrays.asList(files));
            allFiles.sort(Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
        }
        applyFilter(searchInput.getText().toString());
    }

    private void applyFilter(String query) {
        shownFiles.clear();
        String lower = query == null ? "" : query.toLowerCase(Locale.ROOT);
        for (File file : allFiles) {
            if (lower.isEmpty() || file.getName().toLowerCase(Locale.ROOT).contains(lower)) {
                shownFiles.add(file);
            }
        }
        nothingText.setVisibility(shownFiles.isEmpty() ? View.VISIBLE : View.GONE);
        adapter.notifyDataSetChanged();
    }

    // ------------------------------------------------------------- operations

    private void startImport() {
        importLauncher.launch(new String[]{"*/*"});
    }

    private void importLayout(Uri uri) {
        runAsync(() -> {
            String name = queryDisplayName(uri);
            if (name == null || name.isEmpty()) name = "imported_layout.json";
            if (!name.toLowerCase(Locale.ROOT).endsWith(".json")) name += ".json";

            File target = new File(PathManager.DIR_CTRLMAP_PATH, name);
            try (InputStream in = getContentResolver().openInputStream(uri);
                 OutputStream out = new FileOutputStream(target)) {
                if (in == null) throw new IllegalStateException("Cannot open the selected file");
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
            } catch (Exception e) {
                runOnUiThread(() -> {
                    Tools.showError(this, getString(R.string.controls_import_failed), e);
                    refresh();
                });
                return;
            }
            runOnUiThread(() -> {
                Tools.showToast(this, R.string.file_added);
                refresh();
            });
        });
    }

    private String queryDisplayName(Uri uri) {
        try (android.database.Cursor cursor = getContentResolver().query(
                uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (index >= 0) return cursor.getString(index);
            }
        } catch (Exception ignored) {
        }
        String path = uri.getLastPathSegment();
        return path != null ? new File(path).getName() : null;
    }

    private void showCreateDialog() {
        EditControlInfoDialog dialog = new EditControlInfoDialog(this, true, null, new ControlInfoData());
        dialog.setTitle(getString(R.string.controls_create_new));
        dialog.setOnConfirmClickListener((fileName, info) -> {
            File file = new File(PathManager.DIR_CTRLMAP_PATH, fileName + ".json");
            if (file.exists()) {
                dialog.getFileNameEditBox().setError(getString(R.string.file_rename_exitis));
                return;
            }

            CustomControls layout = new CustomControls();
            layout.mControlInfoDataList = info;
            try {
                layout.save(file.getAbsolutePath());
            } catch (Exception e) {
                Tools.showError(this, getString(R.string.controls_create_failed), e);
                return;
            }

            dialog.dismiss();
            refresh();
        });
        dialog.show();
    }

    private void showInfoDialog(File file) {
        CustomControls layout;
        try {
            layout = LayoutConverter.loadAndConvertIfNecessary(this, file.getAbsolutePath());
        } catch (Exception e) {
            Tools.showError(this, e);
            return;
        }
        if (layout == null) return;

        ControlInfoData info = layout.mControlInfoDataList;
        if (info == null) info = new ControlInfoData();
        info.fileName = file.getName();

        EditControlInfoDialog dialog = new EditControlInfoDialog(
                this, false, removeSuffix(file.getName()), info);
        dialog.setTitle(getString(R.string.controls_info_view));
        dialog.setOnConfirmClickListener((fileName, newInfo) -> {
            layout.mControlInfoDataList = newInfo;
            try {
                layout.save(file.getAbsolutePath());
            } catch (Exception e) {
                Tools.showError(this, e);
                return;
            }
            dialog.dismiss();
            refresh();
        });
        dialog.show();
    }

    private void showActionsDialog(File file) {
        String[] items = {
                getString(R.string.generic_edit),
                getString(R.string.file_rename),
                getString(R.string.file_share),
                getString(R.string.file_delete)
        };
        new AlertDialog.Builder(this)
                .setTitle(file.getName())
                .setItems(items, (dialog, which) -> {
                    switch (which) {
                        case 0: openEditor(file); break;
                        case 1: showRenameDialog(file); break;
                        case 2: shareLayout(file); break;
                        case 3: showDeleteDialog(file); break;
                    }
                })
                .setNegativeButton(R.string.generic_cancel, null)
                .show();
    }

    private void openEditor(File file) {
        Intent intent = new Intent(this, CustomControlsActivity.class);
        intent.putExtra(CustomControlsActivity.BUNDLE_CONTROL_PATH, file.getAbsolutePath());
        startActivity(intent);
    }

    private void showRenameDialog(File file) {
        EditText input = new EditText(this);
        input.setHint(R.string.file_rename_hint);
        input.setText(removeSuffix(file.getName()));
        input.setSingleLine(true);

        new AlertDialog.Builder(this)
                .setTitle(R.string.file_rename)
                .setView(input)
                .setNegativeButton(R.string.generic_cancel, null)
                .setPositiveButton(R.string.generic_save, (dialog, which) -> {
                    String newName = input.getText().toString().trim();
                    if (newName.isEmpty()) return;
                    if (!newName.toLowerCase(Locale.ROOT).endsWith(".json")) newName += ".json";

                    File target = new File(file.getParentFile(), newName);
                    if (target.exists()) {
                        Tools.showToast(this, R.string.file_rename_exitis);
                        return;
                    }
                    if (file.renameTo(target)) {
                        String defaultPath = AllSettings.getDefaultCtrl().getValue();
                        if (file.getAbsolutePath().equals(defaultPath)) {
                            AllSettings.getDefaultCtrl().put(target.getAbsolutePath()).save();
                        }
                        refresh();
                    }
                })
                .show();
    }

    private void showDeleteDialog(File file) {
        new TipDialog.Builder(this)
                .setTitle(R.string.file_delete)
                .setMessage(getString(R.string.controls_confirm_delete) + "\n" + file.getName())
                .setConfirm(R.string.generic_confirm)
                .setCancel(R.string.generic_cancel)
                .setConfirmClickListener(checked -> {
                    if (file.delete()) {
                        String defaultPath = AllSettings.getDefaultCtrl().getValue();
                        if (file.getAbsolutePath().equals(defaultPath)) {
                            AllSettings.getDefaultCtrl().put("").save();
                        }
                        refresh();
                    }
                })
                .showDialog();
    }

    private void shareLayout(File file) {
        try {
            String json = Tools.read(file);
            Intent shareIntent = new Intent(Intent.ACTION_SEND);
            shareIntent.setType("application/json");
            shareIntent.putExtra(Intent.EXTRA_TEXT, json);
            shareIntent.putExtra(Intent.EXTRA_SUBJECT, file.getName());
            startActivity(Intent.createChooser(shareIntent, file.getName()));
        } catch (Exception e) {
            Tools.showError(this, e);
        }
    }

    private void showSetDefaultDialog(File file) {
        new TipDialog.Builder(this)
                .setTitle(R.string.pedit_control)
                .setMessage(R.string.controls_set_default_message)
                .setConfirm(R.string.generic_confirm)
                .setCancel(R.string.generic_cancel)
                .setConfirmClickListener(checked -> {
                    AllSettings.getDefaultCtrl().put(file.getAbsolutePath()).save();
                    Tools.showToast(this, R.string.controls_default_set);
                    if (mSelectControl) {
                        Intent result = new Intent();
                        result.putExtra(BUNDLE_SELECT_CONTROL, file.getAbsolutePath());
                        setResult(Activity.RESULT_OK, result);
                        finish();
                    }
                })
                .showDialog();
    }

    // --------------------------------------------------------------- helpers

    private static String removeSuffix(String name) {
        return name.endsWith(".json") ? name.substring(0, name.length() - 5) : name;
    }

    private void toggleSearch() {
        mSearchVisible = !mSearchVisible;
        searchInput.setVisibility(mSearchVisible ? View.VISIBLE : View.GONE);
        if (mSearchVisible) {
            searchInput.requestFocus();
            searchInput.setText("");
        } else {
            searchInput.clearFocus();
            applyFilter("");
        }
    }

    private void runAsync(Runnable runnable) {
        executor.execute(() -> {
            try {
                runnable.run();
            } catch (Exception e) {
                Tools.showError(this, e);
            }
        });
    }

    // ---------------------------------------------------------------- adapter

    private class ControlAdapter extends RecyclerView.Adapter<ControlAdapter.ViewHolder> {

        @Override
        public ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_control_layout, parent, false);
            return new ViewHolder(view);
        }

        @Override
        public void onBindViewHolder(ViewHolder holder, int position) {
            File file = shownFiles.get(position);
            ControlInfoData info = readInfo(file);

            holder.title.setText(info != null && isNotEmpty(info.name) ? info.name : file.getName());
            holder.desc.setText(info != null && isNotEmpty(info.desc)
                    ? info.desc : getString(R.string.controls_info_no_info));
            holder.author.setText(info != null && isNotEmpty(info.author)
                    ? "Author: " + info.author : "");

            boolean isDefault = file.getAbsolutePath().equals(AllSettings.getDefaultCtrl().getValue());
            holder.itemView.setAlpha(isDefault ? 1f : 0.85f);

            holder.itemView.setOnClickListener(v -> {
                if (mSelectControl) {
                    showSetDefaultDialog(file);
                } else {
                    showActionsDialog(file);
                }
            });
            holder.itemView.setOnLongClickListener(v -> {
                showSetDefaultDialog(file);
                return true;
            });
            holder.infoButton.setOnClickListener(v -> showInfoDialog(file));
        }

        @Override
        public int getItemCount() {
            return shownFiles.size();
        }

        private ControlInfoData readInfo(File file) {
            try {
                CustomControls layout = LayoutConverter.loadAndConvertIfNecessary(
                        ControlLayoutsActivity.this, file.getAbsolutePath());
                return layout != null ? layout.mControlInfoDataList : null;
            } catch (Exception e) {
                return null;
            }
        }

        private boolean isNotEmpty(String value) {
            return value != null && !value.isEmpty() && !"null".equals(value);
        }

        class ViewHolder extends RecyclerView.ViewHolder {
            final ImageView image;
            final TextView title;
            final TextView desc;
            final TextView author;
            final Button infoButton;

            ViewHolder(View itemView) {
                super(itemView);
                image = itemView.findViewById(R.id.image);
                title = itemView.findViewById(R.id.title);
                desc = itemView.findViewById(R.id.desc);
                author = itemView.findViewById(R.id.author);
                infoButton = itemView.findViewById(R.id.info_button);
            }
        }
    }
}
