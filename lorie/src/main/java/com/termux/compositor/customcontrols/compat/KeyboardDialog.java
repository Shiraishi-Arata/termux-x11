package com.termux.compositor.customcontrols.compat;

import android.content.Context;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;

import com.termux.compositor.R;
import com.termux.compositor.customcontrols.ControlData;

import java.util.ArrayList;
import java.util.List;

/**
 * Full keyboard key picker, ported from YukariLauncher's {@code KeyboardDialog}.
 *
 * <p>Each key returns the index the port's keycode spinners expect: the special
 * buttons occupy {@code 0 .. specialCount-1} (reversed, so "Keyboard" is the
 * highest) and the regular keys follow at {@code specialCount + keyIndex}.
 */
public class KeyboardDialog extends ImmersiveDialog implements View.OnClickListener {

    public interface OnKeycodeSelectListener {
        void onKeycodeSelected(int index);
    }

    public interface OnMultiKeycodeSelectListener {
        void onMultiKeycodeSelected(int[] indices);
    }

    /** View id paired with the GLFW keycode it represents. */
    private static final int[] KEY_TABLE = {
            R.id.keyboard_esc, LwjglGlfwKeycode.GLFW_KEY_ESCAPE,
            R.id.keyboard_f1, LwjglGlfwKeycode.GLFW_KEY_F1,
            R.id.keyboard_f2, LwjglGlfwKeycode.GLFW_KEY_F2,
            R.id.keyboard_f3, LwjglGlfwKeycode.GLFW_KEY_F3,
            R.id.keyboard_f4, LwjglGlfwKeycode.GLFW_KEY_F4,
            R.id.keyboard_f5, LwjglGlfwKeycode.GLFW_KEY_F5,
            R.id.keyboard_f6, LwjglGlfwKeycode.GLFW_KEY_F6,
            R.id.keyboard_f7, LwjglGlfwKeycode.GLFW_KEY_F7,
            R.id.keyboard_f8, LwjglGlfwKeycode.GLFW_KEY_F8,
            R.id.keyboard_f9, LwjglGlfwKeycode.GLFW_KEY_F9,
            R.id.keyboard_f10, LwjglGlfwKeycode.GLFW_KEY_F10,
            R.id.keyboard_f11, LwjglGlfwKeycode.GLFW_KEY_F11,
            R.id.keyboard_f12, LwjglGlfwKeycode.GLFW_KEY_F12,
            R.id.keyboard_grave, LwjglGlfwKeycode.GLFW_KEY_GRAVE_ACCENT,
            R.id.keyboard_1, LwjglGlfwKeycode.GLFW_KEY_1,
            R.id.keyboard_2, LwjglGlfwKeycode.GLFW_KEY_2,
            R.id.keyboard_3, LwjglGlfwKeycode.GLFW_KEY_3,
            R.id.keyboard_4, LwjglGlfwKeycode.GLFW_KEY_4,
            R.id.keyboard_5, LwjglGlfwKeycode.GLFW_KEY_5,
            R.id.keyboard_6, LwjglGlfwKeycode.GLFW_KEY_6,
            R.id.keyboard_7, LwjglGlfwKeycode.GLFW_KEY_7,
            R.id.keyboard_8, LwjglGlfwKeycode.GLFW_KEY_8,
            R.id.keyboard_9, LwjglGlfwKeycode.GLFW_KEY_9,
            R.id.keyboard_0, LwjglGlfwKeycode.GLFW_KEY_0,
            R.id.keyboard_minus, LwjglGlfwKeycode.GLFW_KEY_MINUS,
            R.id.keyboard_equals, LwjglGlfwKeycode.GLFW_KEY_EQUAL,
            R.id.keyboard_backspace, LwjglGlfwKeycode.GLFW_KEY_BACKSPACE,
            R.id.keyboard_tab, LwjglGlfwKeycode.GLFW_KEY_TAB,
            R.id.keyboard_q, LwjglGlfwKeycode.GLFW_KEY_Q,
            R.id.keyboard_w, LwjglGlfwKeycode.GLFW_KEY_W,
            R.id.keyboard_e, LwjglGlfwKeycode.GLFW_KEY_E,
            R.id.keyboard_r, LwjglGlfwKeycode.GLFW_KEY_R,
            R.id.keyboard_t, LwjglGlfwKeycode.GLFW_KEY_T,
            R.id.keyboard_y, LwjglGlfwKeycode.GLFW_KEY_Y,
            R.id.keyboard_u, LwjglGlfwKeycode.GLFW_KEY_U,
            R.id.keyboard_i, LwjglGlfwKeycode.GLFW_KEY_I,
            R.id.keyboard_o, LwjglGlfwKeycode.GLFW_KEY_O,
            R.id.keyboard_p, LwjglGlfwKeycode.GLFW_KEY_P,
            R.id.keyboard_left_bracket, LwjglGlfwKeycode.GLFW_KEY_LEFT_BRACKET,
            R.id.keyboard_right_bracket, LwjglGlfwKeycode.GLFW_KEY_RIGHT_BRACKET,
            R.id.keyboard_backslash, LwjglGlfwKeycode.GLFW_KEY_BACKSLASH,
            R.id.keyboard_capslock, LwjglGlfwKeycode.GLFW_KEY_CAPS_LOCK,
            R.id.keyboard_a, LwjglGlfwKeycode.GLFW_KEY_A,
            R.id.keyboard_s, LwjglGlfwKeycode.GLFW_KEY_S,
            R.id.keyboard_d, LwjglGlfwKeycode.GLFW_KEY_D,
            R.id.keyboard_f, LwjglGlfwKeycode.GLFW_KEY_F,
            R.id.keyboard_g, LwjglGlfwKeycode.GLFW_KEY_G,
            R.id.keyboard_h, LwjglGlfwKeycode.GLFW_KEY_H,
            R.id.keyboard_j, LwjglGlfwKeycode.GLFW_KEY_J,
            R.id.keyboard_k, LwjglGlfwKeycode.GLFW_KEY_K,
            R.id.keyboard_l, LwjglGlfwKeycode.GLFW_KEY_L,
            R.id.keyboard_semicolon, LwjglGlfwKeycode.GLFW_KEY_SEMICOLON,
            R.id.keyboard_apostrophe, LwjglGlfwKeycode.GLFW_KEY_APOSTROPHE,
            R.id.keyboard_enter, LwjglGlfwKeycode.GLFW_KEY_ENTER,
            R.id.keyboard_left_shift, LwjglGlfwKeycode.GLFW_KEY_LEFT_SHIFT,
            R.id.keyboard_z, LwjglGlfwKeycode.GLFW_KEY_Z,
            R.id.keyboard_x, LwjglGlfwKeycode.GLFW_KEY_X,
            R.id.keyboard_c, LwjglGlfwKeycode.GLFW_KEY_C,
            R.id.keyboard_v, LwjglGlfwKeycode.GLFW_KEY_V,
            R.id.keyboard_b, LwjglGlfwKeycode.GLFW_KEY_B,
            R.id.keyboard_n, LwjglGlfwKeycode.GLFW_KEY_N,
            R.id.keyboard_m, LwjglGlfwKeycode.GLFW_KEY_M,
            R.id.keyboard_comma, LwjglGlfwKeycode.GLFW_KEY_COMMA,
            R.id.keyboard_period, LwjglGlfwKeycode.GLFW_KEY_PERIOD,
            R.id.keyboard_slash, LwjglGlfwKeycode.GLFW_KEY_SLASH,
            R.id.keyboard_right_shift, LwjglGlfwKeycode.GLFW_KEY_RIGHT_SHIFT,
            R.id.keyboard_left_ctrl, LwjglGlfwKeycode.GLFW_KEY_LEFT_CONTROL,
            R.id.keyboard_left_super, LwjglGlfwKeycode.GLFW_KEY_LEFT_SUPER,
            R.id.keyboard_left_alt, LwjglGlfwKeycode.GLFW_KEY_LEFT_ALT,
            R.id.keyboard_space, LwjglGlfwKeycode.GLFW_KEY_SPACE,
            R.id.keyboard_right_alt, LwjglGlfwKeycode.GLFW_KEY_RIGHT_ALT,
            R.id.keyboard_right_super, LwjglGlfwKeycode.GLFW_KEY_RIGHT_SUPER,
            R.id.keyboard_right_ctrl, LwjglGlfwKeycode.GLFW_KEY_RIGHT_CONTROL,
            R.id.keyboard_pause, LwjglGlfwKeycode.GLFW_KEY_PAUSE,
            R.id.keyboard_insert, LwjglGlfwKeycode.GLFW_KEY_INSERT,
            R.id.keyboard_home, LwjglGlfwKeycode.GLFW_KEY_HOME,
            R.id.keyboard_end, LwjglGlfwKeycode.GLFW_KEY_END,
            R.id.keyboard_page_up, LwjglGlfwKeycode.GLFW_KEY_PAGE_UP,
            R.id.keyboard_page_down, LwjglGlfwKeycode.GLFW_KEY_PAGE_DOWN,
            R.id.keyboard_up, LwjglGlfwKeycode.GLFW_KEY_UP,
            R.id.keyboard_left, LwjglGlfwKeycode.GLFW_KEY_LEFT,
            R.id.keyboard_down, LwjglGlfwKeycode.GLFW_KEY_DOWN,
            R.id.keyboard_right, LwjglGlfwKeycode.GLFW_KEY_RIGHT,
            R.id.keyboard_num_lock, LwjglGlfwKeycode.GLFW_KEY_NUM_LOCK,
            R.id.keyboard_kp_divide, LwjglGlfwKeycode.GLFW_KEY_KP_DIVIDE,
            R.id.keyboard_kp_multiply, LwjglGlfwKeycode.GLFW_KEY_KP_MULTIPLY,
            R.id.keyboard_kp_7, LwjglGlfwKeycode.GLFW_KEY_KP_7,
            R.id.keyboard_kp_8, LwjglGlfwKeycode.GLFW_KEY_KP_8,
            R.id.keyboard_kp_9, LwjglGlfwKeycode.GLFW_KEY_KP_9,
            R.id.keyboard_kp_4, LwjglGlfwKeycode.GLFW_KEY_KP_4,
            R.id.keyboard_kp_5, LwjglGlfwKeycode.GLFW_KEY_KP_5,
            R.id.keyboard_kp_6, LwjglGlfwKeycode.GLFW_KEY_KP_6,
            R.id.keyboard_kp_1, LwjglGlfwKeycode.GLFW_KEY_KP_1,
            R.id.keyboard_kp_2, LwjglGlfwKeycode.GLFW_KEY_KP_2,
            R.id.keyboard_kp_3, LwjglGlfwKeycode.GLFW_KEY_KP_3,
            R.id.keyboard_kp_0, LwjglGlfwKeycode.GLFW_KEY_KP_0,
            R.id.keyboard_kp_decimal, LwjglGlfwKeycode.GLFW_KEY_KP_DECIMAL,
            R.id.keyboard_kp_subract, LwjglGlfwKeycode.GLFW_KEY_KP_SUBTRACT,
            R.id.keyboard_kp_add, LwjglGlfwKeycode.GLFW_KEY_KP_ADD,
            R.id.keyboard_kp_enter, LwjglGlfwKeycode.GLFW_KEY_KP_ENTER
    };

    private final List<View> selectedViews = new ArrayList<>();
    private final List<Integer> selectedKeycodes = new ArrayList<>();

    private OnKeycodeSelectListener keycodeSelectListener;
    private OnMultiKeycodeSelectListener multiKeycodeSelectListener;
    private boolean showSpecialButtons = true;

    private ViewGroup specialKeyLayout;
    private View operateLayout;
    private View closeButton;
    private View closeButton1;
    private View sendButton;

    private int specialCount;

    public KeyboardDialog(Context context) {
        super(context, R.style.ContentDialog);
    }

    public KeyboardDialog setShowSpecialButtons(boolean show) {
        showSpecialButtons = show;
        return this;
    }

    public KeyboardDialog setOnKeycodeSelectListener(OnKeycodeSelectListener listener) {
        keycodeSelectListener = listener;
        return this;
    }

    public KeyboardDialog setOnMultiKeycodeSelectListener(OnMultiKeycodeSelectListener listener) {
        multiKeycodeSelectListener = listener;
        return this;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.dialog_keyboard);

        specialKeyLayout = findViewById(R.id.special_key);
        operateLayout = findViewById(R.id.operate_layout);
        closeButton = findViewById(R.id.close);
        closeButton1 = findViewById(R.id.close1);
        sendButton = findViewById(R.id.send);

        Window window = getWindow();
        if (window != null) {
            int margin = (int) Tools.dpToPx(12);
            WindowManager.LayoutParams params = window.getAttributes();
            params.width = Tools.currentDisplayMetrics.widthPixels - 2 * margin;
            params.height = Tools.currentDisplayMetrics.heightPixels - 2 * margin;
            window.setAttributes(params);
            window.setGravity(Gravity.CENTER);
        }

        specialCount = ControlData.buildSpecialButtonArray(getContext()).size();

        setupSpecialButtons();
        setupKeyboardKeys();

        closeButton.setOnClickListener(this);
        closeButton1.setOnClickListener(this);
        sendButton.setOnClickListener(this);

        boolean multi = multiKeycodeSelectListener != null;
        operateLayout.setVisibility(multi ? View.VISIBLE : View.GONE);
        closeButton.setVisibility(multi ? View.GONE : View.VISIBLE);
    }

    private void setupSpecialButtons() {
        specialKeyLayout.removeAllViews();

        if (showSpecialButtons) {
            ControlData[] specials = ControlData.getSpecialButtons(getContext());
            for (int i = 0; i < specials.length; i++) {
                View key = createKey(specials[i].name);
                // The spinner stores special buttons reversed: "Keyboard" is last.
                key.setTag(specialCount - 1 - i);
                key.setOnClickListener(this);
                specialKeyLayout.addView(key);
            }
        }

        // "Unspecified" is the first entry of the regular key list.
        View unspecified = createKey(getContext().getString(R.string.keycode_unspecified));
        unspecified.setTag(specialCount);
        unspecified.setOnClickListener(this);
        specialKeyLayout.addView(unspecified);
    }

    private void setupKeyboardKeys() {
        for (int i = 0; i < KEY_TABLE.length; i += 2) {
            View key = findViewById(KEY_TABLE[i]);
            if (key == null) continue;
            key.setTag(specialCount + EfficientAndroidLWJGLKeycode.getIndexByValue(KEY_TABLE[i + 1]));
            key.setOnClickListener(this);
        }
    }

    private View createKey(String text) {
        AnimButton key = new AnimButton(getContext());
        key.setText(text);
        key.setTextSize(TypedValue.COMPLEX_UNIT_PX, Tools.dpToPx(9.6f));

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, (int) Tools.dpToPx(45));
        params.setMargins(0, 0, (int) Tools.dpToPx(6), (int) Tools.dpToPx(6));
        key.setLayoutParams(params);
        return key;
    }

    @Override
    public void onClick(View v) {
        if (v == closeButton || v == closeButton1) {
            closeDialog();
        } else if (v == sendButton) {
            if (!selectedKeycodes.isEmpty() && multiKeycodeSelectListener != null) {
                int[] indices = new int[selectedKeycodes.size()];
                for (int i = 0; i < indices.length; i++) indices[i] = selectedKeycodes.get(i);
                multiKeycodeSelectListener.onMultiKeycodeSelected(indices);
            }
            closeDialog();
        } else if (v.getTag() instanceof Integer) {
            onKeycodeSelect(v, (Integer) v.getTag());
        }
    }

    private void onKeycodeSelect(View view, int index) {
        if (keycodeSelectListener != null) {
            keycodeSelectListener.onKeycodeSelected(index);
            dismiss();
        } else if (multiKeycodeSelectListener != null) {
            if (selectedViews.contains(view)) {
                selectedViews.remove(view);
                selectedKeycodes.remove(Integer.valueOf(index));
                view.setSelected(false);
            } else {
                selectedViews.add(view);
                selectedKeycodes.add(index);
                view.setSelected(true);
            }
        }
    }

    private void closeDialog() {
        for (View view : selectedViews) view.setSelected(false);
        selectedViews.clear();
        selectedKeycodes.clear();
        dismiss();
    }
}
