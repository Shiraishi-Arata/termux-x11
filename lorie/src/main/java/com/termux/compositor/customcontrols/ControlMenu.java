package com.termux.compositor.customcontrols;

import android.content.Context;
import android.content.Intent;
import android.provider.DocumentsContract;
import android.text.InputType;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.termux.compositor.R;
import com.termux.compositor.customcontrols.compat.AllSettings;
import com.termux.compositor.customcontrols.compat.Task;
import com.termux.compositor.customcontrols.compat.TaskExecutors;
import com.termux.compositor.customcontrols.compat.Tools;

/**
 * Java port of YukariLauncher's ControlMenu, wiring the side menu to the
 * ported ControlLayout editor.
 */
public class ControlMenu implements View.OnClickListener, SeekBar.OnSeekBarChangeListener,
        CompoundButton.OnCheckedChangeListener {

    private final Context context;
    private final EditorExitable exitListener;
    private final ControlLayout controlLayout;
    private final View menuView;
    private final boolean export;
    private Runnable scaleChangeListener = null;

    private static final int MIN_CONTROL_SCALE = 10;
    private static final int MAX_CONTROL_SCALE = 300;

    public ControlMenu(Context context, EditorExitable exitListener, ControlLayout controlLayout,
                       View menuView, boolean export) {
        this.context = context;
        this.exitListener = exitListener;
        this.controlLayout = controlLayout;
        this.menuView = menuView;
        this.export = export;

        View addButton = menuView.findViewById(R.id.add_button);
        View addDrawer = menuView.findViewById(R.id.add_drawer);
        View addJoystick = menuView.findViewById(R.id.add_joystick);
        View load = menuView.findViewById(R.id.load);
        View save = menuView.findViewById(R.id.save);
        View saveAndExit = menuView.findViewById(R.id.save_and_exit);
        View saveAndExport = menuView.findViewById(R.id.save_and_export);
        View snappingLayout = menuView.findViewById(R.id.snapping_layout);
        CompoundButton snapping = menuView.findViewById(R.id.snapping);
        SeekBar snappingDistance = menuView.findViewById(R.id.snapping_distance);
        TextView snappingDistanceValue = menuView.findViewById(R.id.snapping_distance_value);
        View snappingDistanceAdd = menuView.findViewById(R.id.snapping_distance_add);
        View snappingDistanceRemove = menuView.findViewById(R.id.snapping_distance_remove);
        View selectDefault = menuView.findViewById(R.id.select_default);
        View exit = menuView.findViewById(R.id.exit);
        SeekBar scaleSeekBar = menuView.findViewById(R.id.controls_scale_seekbar);
        TextView scaleValue = menuView.findViewById(R.id.controls_scale_value);

        addButton.setOnClickListener(this);
        addDrawer.setOnClickListener(this);
        addJoystick.setOnClickListener(this);
        load.setOnClickListener(this);
        save.setOnClickListener(this);
        saveAndExit.setOnClickListener(this);
        saveAndExport.setOnClickListener(this);
        snappingLayout.setOnClickListener(this);
        snapping.setOnCheckedChangeListener(this);
        snappingDistance.setOnSeekBarChangeListener(this);
        snappingDistanceAdd.setOnClickListener(this);
        snappingDistanceRemove.setOnClickListener(this);
        selectDefault.setOnClickListener(this);
        exit.setOnClickListener(this);

        snapping.setChecked(AllSettings.getButtonSnapping().getValue());
        snappingDistance.setProgress(AllSettings.getButtonSnappingDistance().getValue());
        updateSeekbarValue(snappingDistance.getProgress(), snappingDistanceValue);

        scaleSeekBar.setProgress(AllSettings.getButtonScale().getValue().intValue());
        updateScaleValue(scaleSeekBar.getProgress(), scaleValue);
        scaleSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) applyScale(progress, seekBar, scaleValue);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        // Yukari/Zalith behaviour: tapping the row opens a numeric input dialog.
        View scaleLayout = menuView.findViewById(R.id.controls_scale_layout);
        scaleLayout.setOnClickListener(v -> showScaleInputDialog(scaleSeekBar, scaleValue));

        saveAndExport.setVisibility(export ? View.VISIBLE : View.GONE);
    }

    private void applyScale(int value, SeekBar seekBar, TextView valueView) {
        int clamped = Math.max(MIN_CONTROL_SCALE, Math.min(MAX_CONTROL_SCALE, value));
        seekBar.setProgress(clamped);
        updateScaleValue(clamped, valueView);
        AllSettings.getButtonScale().put((float) clamped).save();
        if (scaleChangeListener != null) scaleChangeListener.run();
    }

    private void showScaleInputDialog(final SeekBar seekBar, final TextView valueView) {
        EditText input = new EditText(context);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setText(String.valueOf(seekBar.getProgress()));
        input.setSelectAllOnFocus(true);

        new AlertDialog.Builder(context)
                .setTitle(R.string.controls_layout_scale)
                .setView(input)
                .setNegativeButton(R.string.generic_cancel, null)
                .setPositiveButton(R.string.generic_confirm, (dialog, which) -> {
                    String text = input.getText().toString().trim();
                    int value;
                    try {
                        value = Integer.parseInt(text);
                    } catch (NumberFormatException e) {
                        input.setError(context.getString(R.string.generic_input_invalid));
                        return;
                    }
                    if (value < MIN_CONTROL_SCALE || value > MAX_CONTROL_SCALE) {
                        input.setError(context.getString(R.string.generic_input_out_of_range,
                                MIN_CONTROL_SCALE, MAX_CONTROL_SCALE));
                        return;
                    }
                    applyScale(value, seekBar, valueView);
                })
                .show();
    }

    private void updateScaleValue(int progress, TextView valueView) {
        if (valueView != null) valueView.setText(progress + "%");
    }

    /** Called after the user moves the control-scale slider. */
    public void setScaleChangeListener(Runnable scaleChangeListener) {
        this.scaleChangeListener = scaleChangeListener;
    }

    @Override
    public void onClick(View v) {
        int id = v.getId();
        if (id == R.id.add_button) {
            controlLayout.addControlButton(new ControlData(context.getString(R.string.controls_add_control_button)));
        } else if (id == R.id.add_drawer) {
            controlLayout.addDrawer(new ControlDrawerData());
        } else if (id == R.id.add_joystick) {
            controlLayout.addJoystickButton(new ControlJoystickData());
        } else if (id == R.id.load) {
            controlLayout.openLoadDialog();
        } else if (id == R.id.save) {
            controlLayout.openSaveDialog();
        } else if (id == R.id.save_and_exit) {
            controlLayout.openSaveAndExitDialog(exitListener);
        } else if (id == R.id.save_and_export) {
            try {
                String jsonPath = controlLayout.saveToDirectory(controlLayout.mLayoutFileName);
                String json = Tools.read(jsonPath);
                Intent shareIntent = new Intent();
                shareIntent.setAction(Intent.ACTION_SEND);
                shareIntent.putExtra(Intent.EXTRA_TEXT, json);
                shareIntent.setType("application/json");
                context.startActivity(Intent.createChooser(shareIntent, controlLayout.mLayoutFileName));
            } catch (Exception e) {
                Tools.showError(context, e);
            }
        } else if (id == R.id.snapping_layout) {
            CompoundButton snapping = menuView.findViewById(R.id.snapping);
            snapping.setChecked(!snapping.isChecked());
        } else if (id == R.id.snapping_distance_add) {
            SeekBar bar = menuView.findViewById(R.id.snapping_distance);
            adjustSeekbar(bar, 1);
        } else if (id == R.id.snapping_distance_remove) {
            SeekBar bar = menuView.findViewById(R.id.snapping_distance);
            adjustSeekbar(bar, -1);
        } else if (id == R.id.select_default) {
            controlLayout.openSetDefaultDialog();
        } else if (id == R.id.exit) {
            controlLayout.openExitDialog(exitListener);
        }
    }

    private void adjustSeekbar(SeekBar seekBar, int delta) {
        int progress = seekBar.getProgress() + delta;
        progress = Math.max(seekBar.getMin(), Math.min(seekBar.getMax(), progress));
        seekBar.setProgress(progress);
        updateSeekbarValue(progress, menuView.findViewById(R.id.snapping_distance_value));
        AllSettings.getButtonSnappingDistance().put(progress).save();
    }

    private void updateSeekbarValue(int progress, TextView valueView) {
        if (valueView != null) valueView.setText(String.valueOf(progress) + "dp");
    }

    @Override
    public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
        updateSeekbarValue(progress, menuView.findViewById(R.id.snapping_distance_value));
    }

    @Override
    public void onStartTrackingTouch(SeekBar seekBar) {
    }

    @Override
    public void onStopTrackingTouch(SeekBar seekBar) {
        updateSeekbarValue(seekBar.getProgress(), menuView.findViewById(R.id.snapping_distance_value));
        AllSettings.getButtonSnappingDistance().put(seekBar.getProgress()).save();
    }

    @Override
    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
        AllSettings.getButtonSnapping().put(isChecked).save();
    }
}
