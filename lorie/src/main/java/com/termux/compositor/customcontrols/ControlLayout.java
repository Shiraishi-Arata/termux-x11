package com.termux.compositor.customcontrols;

import static android.content.Context.INPUT_METHOD_SERVICE;
import static com.termux.compositor.customcontrols.compat.Tools.currentDisplayMetrics;
import static com.termux.compositor.customcontrols.compat.CallbackBridge.isGrabbing;

import android.annotation.SuppressLint;
import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.Toast;

import com.google.gson.JsonSyntaxException;
import com.termux.compositor.R;
import com.termux.compositor.customcontrols.compat.CallbackBridge;
import com.termux.compositor.customcontrols.compat.Logging;
import com.termux.compositor.customcontrols.compat.LwjglGlfwKeycode;
import com.termux.compositor.customcontrols.compat.AllSettings;
import com.termux.compositor.customcontrols.compat.Task;
import com.termux.compositor.customcontrols.compat.TaskExecutors;
import com.termux.compositor.customcontrols.compat.EditControlInfoDialog;
import com.termux.compositor.customcontrols.compat.SelectControlsDialog;
import com.termux.compositor.customcontrols.compat.TipDialog;
import com.termux.compositor.customcontrols.ControlInfoData;
import com.termux.compositor.customcontrols.compat.PathManager;
import com.termux.compositor.customcontrols.compat.StringUtilsKt;

import com.termux.compositor.customcontrols.compat.Tools;
import com.termux.compositor.customcontrols.buttons.ControlButton;
import com.termux.compositor.customcontrols.buttons.ControlDrawer;
import com.termux.compositor.customcontrols.buttons.ControlInterface;
import com.termux.compositor.customcontrols.buttons.ControlJoystick;
import com.termux.compositor.customcontrols.buttons.ControlSubButton;
import com.termux.compositor.customcontrols.handleview.ActionRow;
import com.termux.compositor.customcontrols.handleview.ControlHandleView;
import com.termux.compositor.customcontrols.handleview.EditControlPopup;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

public class ControlLayout extends FrameLayout {
	protected CustomControls mLayout;
	private ControlInfoData mInfoData;
	/* Accessible when inside the game by ControlInterface implementations, cached for perf. */
	private View mGameSurface = null;
	private CallbackBridge.InputBridge inputBridge;
	private boolean holdingShift, holdingCtrl, holdingAlt, holdingSuper;

	/* Cache to buttons for performance purposes */
	private List<ControlInterface> mButtons;
	private boolean mModifiable = false;
	private boolean mIsModified;
	private boolean mControlVisible = false;

	private EditControlPopup mControlPopup = null;
	private ControlHandleView mHandleView;
	private ControlButtonMenuListener mMenuListener;
	public ActionRow mActionRow = null;
	public String mLayoutFileName;

	public ControlLayout(Context ctx) {
		super(ctx);
	}

	public ControlLayout(Context ctx, AttributeSet attrs) {
		super(ctx, attrs);
	}


	public void loadLayout(String jsonPath) throws IOException, JsonSyntaxException {
		File jsonFile = jsonPath != null ? new File(jsonPath) : new File(AllSettings.getDefaultCtrl().getValue());

		CustomControls layout;
		if (jsonFile.exists()) {
			layout = LayoutConverter.loadAndConvertIfNecessary(getContext(), jsonFile.getAbsolutePath());
		} else {
			layout = LayoutConverter.loadFromAssets(getContext(), PathManager.DEFAULT_LAYOUT_ASSET);
		}
		if (layout != null) {
			loadLayout(layout);
			if (jsonFile.exists()) {
				mLayoutFileName = StringUtilsKt.removeSuffix(jsonFile.getName(), ".json");
			} else {
				mLayoutFileName = "default";
			}
		}
	}

	public void loadLayout(CustomControls controlLayout) {
		boolean sanitizedModified = false;
		if(controlLayout != null) {
			sanitizedModified = LayoutSanitizer.sanitizeLayout(controlLayout);
		}
		mInfoData = controlLayout == null ? null : controlLayout.mControlInfoDataList;
		if (mInfoData == null) {
			mInfoData = new ControlInfoData();
		}

		if(mActionRow == null){
			mActionRow = new ActionRow(getContext());
			addView(mActionRow);
		}

		removeAllButtons();
		if(mLayout != null) {
			mLayout.mControlDataList = null;
			mLayout = null;
		}

		mapTable.clear();

		// Cleanup buttons only when input layout is null
		if (controlLayout == null) return;

		mLayout = controlLayout;
		

		// Joystick(s) first, to workaround the touch dispatch
		for(ControlJoystickData joystick : mLayout.mJoystickDataList){
			addJoystickView(joystick);
		}

		//CONTROL BUTTON
		for (ControlData button : controlLayout.mControlDataList) {
			addControlView(button);
		}

		//CONTROL DRAWER
		for(ControlDrawerData drawerData : controlLayout.mDrawerDataList){
			ControlDrawer drawer = addDrawerView(drawerData);
			if(mModifiable) drawer.areButtonsVisible = true;
		}

		mLayout.scaledAt = AllSettings.getButtonScale().getValue();

		setModified(sanitizedModified);
		mButtons = null;
		getButtonChildren(); // Force refresh
	} // loadLayout

	//CONTROL BUTTON
	public void addControlButton(ControlData controlButton) {
		mLayout.mControlDataList.add(controlButton);
		addControlView(controlButton);
	}

	private void addControlView(ControlData controlButton) {
		final ControlButton view = new ControlButton(this, controlButton);

		if (!mModifiable) {
			view.setAlpha(view.getProperties().opacity);
			view.setFocusable(false);
			view.setFocusableInTouchMode(false);
		}
		addView(view);

		setModified(true);
	}

	// CONTROL DRAWER
	public void addDrawer(ControlDrawerData drawerData){
		mLayout.mDrawerDataList.add(drawerData);
		addDrawerView();
	}

	private void addDrawerView(){
		addDrawerView(null);
	}

	private ControlDrawer addDrawerView(ControlDrawerData drawerData){

		final ControlDrawer view = new ControlDrawer(this,drawerData == null ? mLayout.mDrawerDataList.get(mLayout.mDrawerDataList.size()-1) : drawerData);

		if (!mModifiable) {
			view.setAlpha(view.getProperties().opacity);
			view.setFocusable(false);
			view.setFocusableInTouchMode(false);
		}
		addView(view);
		//CONTROL SUB BUTTON
		for (ControlData subButton : view.getDrawerData().buttonProperties) {
			addSubView(view, subButton);
		}

		setModified(true);
		return view;
	}

	//CONTROL SUB-BUTTON
	public void addSubButton(ControlDrawer drawer, ControlData controlButton){
		//Yep there isn't much here
		drawer.getDrawerData().buttonProperties.add(controlButton);
		addSubView(drawer, drawer.getDrawerData().buttonProperties.get(drawer.getDrawerData().buttonProperties.size()-1 ));
	}

	private void addSubView(ControlDrawer drawer, ControlData controlButton){
		final ControlSubButton view = new ControlSubButton(this, controlButton, drawer);

		if (!mModifiable) {
			view.setAlpha(view.getProperties().opacity);
			view.setFocusable(false);
			view.setFocusableInTouchMode(false);
		}else{
			view.setVisible(true);
		}

		addView(view);
		drawer.addButton(view);


		setModified(true);
	}

	// JOYSTICK BUTTON
	public void addJoystickButton(ControlJoystickData data){
		mLayout.mJoystickDataList.add(data);
		addJoystickView(data);
	}

	private void addJoystickView(ControlJoystickData data){
		ControlJoystick view = new ControlJoystick(this, data);

		if (!mModifiable) {
			view.setAlpha(view.getProperties().opacity);
			view.setFocusable(false);
			view.setFocusableInTouchMode(false);
		}
		addView(view);

	}


	private void removeAllButtons() {
		for(ControlInterface button : getButtonChildren()){
			removeView(button.getControlView());
		}

		//i wanna be sure that all the removed Views will be removed after a reload
		//because if frames will slowly go down after many control changes it will be warm and bad
	}

	public void saveLayout(String path) throws Exception {
		mLayout.save(path);
		setModified(false);
	}

	/** Release all normal, toggle, mouse and joystick input before hiding or disconnecting. */
	public void releaseAllInputs() {
		for (ControlInterface button : new ArrayList<>(getButtonChildren())) {
			button.releaseAllInputs();
		}
		mapTable.clear();
	}

	@Override
	protected void onDetachedFromWindow() {
		releaseAllInputs();
		super.onDetachedFromWindow();
	}

	public void toggleControlVisible(){
		mControlVisible = !mControlVisible;
		setControlVisible(mControlVisible);
	}

	public float getLayoutScale(){
		return mLayout.scaledAt;
	}

	public CustomControls getLayout(){
		return mLayout;
	}

	public void setControlVisible(boolean isVisible) {
		if (mModifiable) return; // Not using on custom controls activity
		if (!isVisible) releaseAllInputs();

		mControlVisible = isVisible;
		for(ControlInterface button : getButtonChildren()){
			button.setVisible(((button.getProperties().displayInGame && isGrabbing()) || (button.getProperties().displayInMenu && !isGrabbing())) && isVisible);
		}
	}

	public void setModifiable(boolean isModifiable) {
		if(!isModifiable && mModifiable){
			removeEditWindow();
		}
		mModifiable = isModifiable;
		if(isModifiable){
			// In edit mode, all controls have to be shown
			for(ControlInterface button : getButtonChildren()){
				button.setVisible(true);
			}
		}
	}

	public boolean getModifiable(){
		return mModifiable;
	}

	public void setModified(boolean isModified) {
		mIsModified = isModified;
	}

	public List<ControlInterface> getButtonChildren(){
		if(mModifiable || mButtons == null){
			mButtons = new ArrayList<>();
			for(int i=0; i<getChildCount(); ++i){
				View v = getChildAt(i);
				if(v instanceof ControlInterface)
					mButtons.add(((ControlInterface) v));
			}
		}

		return mButtons;
	}

	public void refreshControlButtonPositions(){
		for(ControlInterface button : getButtonChildren()){
			button.updateProperties();
		}
	}

    @Override
    public void onViewRemoved(View child) {
        super.onViewRemoved(child);
        if(child instanceof ControlInterface && mControlPopup != null){
            mControlPopup.disappearColor();
            mControlPopup.disappear();
        }
    }

    /**
	 * Load the layout if needed, and pass down the burden of filling values
	 * to the button at hand.
	 */
	public void editControlButton(ControlInterface button){
		if(mControlPopup == null){
			// When the panel is null, it needs to inflate first.
			// So inflate it, then process it on the next frame
			mControlPopup = new EditControlPopup(getContext(), this);
			post(() -> editControlButton(button));
			return;
		}

		mControlPopup.internalChanges = true;
		mControlPopup.setCurrentlyEditedButton(button);

		mControlPopup.appear(button.getControlView().getX() + button.getControlView().getWidth()/2f < currentDisplayMetrics.widthPixels/2f);
		button.loadEditValues(mControlPopup);

		mControlPopup.internalChanges = false;
		mControlPopup.disappearColor();

		if(mHandleView == null){
			mHandleView = new ControlHandleView(getContext());
			addView(mHandleView);
		}
		mHandleView.setControlButton(button);

		//mHandleView.show();
	}

	/** Swap the panel if the button position requires it */
	public void adaptPanelPosition(){
		if(mControlPopup != null) mControlPopup.adaptPanelPosition();
	}


	final HashMap<View, ControlInterface> mapTable = new HashMap<>();

	//While this is called onTouch, this should only be called from a ControlButton.
	public void onTouch(View v, MotionEvent ev) {
		ControlInterface lastControlButton = mapTable.get(v);

		// Map location to screen coordinates
		ev.offsetLocation(v.getX(), v.getY());


		//Check if the action is cancelling, reset the lastControl button associated to the view
		if (ev.getActionMasked() == MotionEvent.ACTION_UP
				|| ev.getActionMasked() == MotionEvent.ACTION_CANCEL
				|| ev.getActionMasked() == MotionEvent.ACTION_POINTER_UP) {
			if (lastControlButton != null) lastControlButton.sendKeyPresses(false);
			mapTable.put(v, null);
			return;
		}

		if (ev.getActionMasked() != MotionEvent.ACTION_MOVE) return;


		//Optimization pass to avoid looking at all children again
		if (lastControlButton != null) {
			if (ev.getX() > lastControlButton.getControlView().getX()
					&& ev.getX() < lastControlButton.getControlView().getX() + lastControlButton.getControlView().getWidth()
					&& ev.getY() > lastControlButton.getControlView().getY()
					&& ev.getY() < lastControlButton.getControlView().getY() + lastControlButton.getControlView().getHeight()) {
				return;
			}
		}

		//Release last keys
		if (lastControlButton != null) lastControlButton.sendKeyPresses(false);
		mapTable.remove(v);

		// Update the state of all swipeable buttons
		for (ControlInterface button : getButtonChildren()) {
			if (!button.getProperties().isSwipeable) continue;

			if (ev.getX() > button.getControlView().getX()
					&& ev.getX() < button.getControlView().getX() + button.getControlView().getWidth()
					&& ev.getY() > button.getControlView().getY()
					&& ev.getY() < button.getControlView().getY() + button.getControlView().getHeight()) {

				//Press the new key
				if (!button.equals(lastControlButton)) {
					button.sendKeyPresses(true);
					mapTable.put(v, button);
					return;
				}

			}
		}
	}

	@SuppressLint("ClickableViewAccessibility")
	@Override
	public boolean onTouchEvent(MotionEvent event) {
		// In game, the touchpad is a child of this layout and sits below the
		// buttons. Android therefore dispatches each pointer to the button under
		// it, or to the touchpad when the touch is on empty screen space. That
		// per-pointer split is what lets one finger drag the cursor while
		// another presses LMB/RMB.
		if (!mModifiable) return false;

		if (mControlPopup == null) return true;

		InputMethodManager imm = (InputMethodManager) getContext().getSystemService(INPUT_METHOD_SERVICE);

		// When the input window cannot be hidden, it returns false
		if(!imm.hideSoftInputFromWindow(getWindowToken(), 0)){
			if(mControlPopup.disappearLayer()){
				mActionRow.setFollowedButton(null);
				mHandleView.hide();
			}
		}
		return true;
	}

	public void removeEditWindow() {
		InputMethodManager imm = (InputMethodManager) getContext().getSystemService(INPUT_METHOD_SERVICE);

		// When the input window cannot be hidden, it returns false
		imm.hideSoftInputFromWindow(getWindowToken(), 0);
		if(mControlPopup != null) {
			mControlPopup.disappearColor();
			mControlPopup.disappear();
		}

		if(mActionRow != null) mActionRow.setFollowedButton(null);
		if(mHandleView != null) mHandleView.hide();
	}

	public void save(String path){
		try {
			mLayout.save(path);
		} catch (IOException e) {
			Logging.e("ControlLayout", "Failed to save the layout at:" + path);}
	}


	public boolean hasMenuButton() {
		for(ControlInterface controlInterface : getButtonChildren()){
			for (int keycode : controlInterface.getProperties().keycodes) {
				if (keycode == ControlData.SPECIALBTN_MENU) return true;
			}
		}
		return false;
	}

	public void setMenuListener(ControlButtonMenuListener menuListener) {
		this.mMenuListener = menuListener;
	}

	public void notifyAppMenu() {
		if(mMenuListener != null) mMenuListener.onClickedMenu();
	}

	/** Cached getter for perf purposes */
	public View getGameSurface(){
		if(mGameSurface == null){
			mGameSurface = findViewById(R.id.main_game_render_view);
		}
		return mGameSurface;
	}

	/** The host supplies the X11 game surface used by passthrough controls. */
	public void setGameSurface(View gameSurface) {
		mGameSurface = gameSurface;
	}

	/** Keeps simultaneous Termux:X11 windows on independent X11 input pipelines. */
	public void setInputBridge(CallbackBridge.InputBridge bridge) {
		inputBridge = bridge;
		holdingShift = holdingCtrl = holdingAlt = holdingSuper = false;
	}

	public int getCurrentMods() {
		if (inputBridge == null) return CallbackBridge.getCurrentMods();
		return (holdingShift ? 0x1 : 0) | (holdingCtrl ? 0x2 : 0) | (holdingAlt ? 0x4 : 0) | (holdingSuper ? 0x8 : 0);
	}

	public void setModifiers(int keycode, boolean isDown) {
		if (inputBridge == null) {
			CallbackBridge.setModifiers(keycode, isDown);
			return;
		}
		switch (keycode) {
			case LwjglGlfwKeycode.GLFW_KEY_LEFT_SHIFT:
			case LwjglGlfwKeycode.GLFW_KEY_RIGHT_SHIFT:
				holdingShift = isDown;
				break;
			case LwjglGlfwKeycode.GLFW_KEY_LEFT_CONTROL:
			case LwjglGlfwKeycode.GLFW_KEY_RIGHT_CONTROL:
				holdingCtrl = isDown;
				break;
			case LwjglGlfwKeycode.GLFW_KEY_LEFT_ALT:
			case LwjglGlfwKeycode.GLFW_KEY_RIGHT_ALT:
				holdingAlt = isDown;
				break;
			case LwjglGlfwKeycode.GLFW_KEY_LEFT_SUPER:
			case LwjglGlfwKeycode.GLFW_KEY_RIGHT_SUPER:
				holdingSuper = isDown;
				break;
			default:
				break;
		}
		inputBridge.setModifiers(keycode, isDown);
	}

	public void sendKeyPress(int keycode, int mods, boolean isDown) {
		if (inputBridge != null) inputBridge.sendKeyPress(keycode, mods, isDown);
		else CallbackBridge.sendKeyPress(keycode, mods, isDown);
	}

	public void sendMouseButton(int button, boolean isDown) {
		if (inputBridge != null) inputBridge.sendMouseButton(button, isDown);
		else CallbackBridge.sendMouseButton(button, isDown);
	}

	public void sendScroll(double xoffset, double yoffset) {
		if (inputBridge != null) inputBridge.sendScroll(xoffset, yoffset);
		else CallbackBridge.sendScroll(xoffset, yoffset);
	}

	public void askToExit(EditorExitable editorExitable) {
		if(mIsModified) {
			openSaveAndExitDialog(editorExitable);
		}else{
			openExitDialog(editorExitable);
		}
	}

	public String saveToDirectory(String name) throws Exception{
		String jsonPath = PathManager.DIR_CTRLMAP_PATH + "/" + name + ".json";
		saveLayout(jsonPath);
		return jsonPath;
	}

	private void saveDialog(String title, Task<?> confirmTask) {
		EditControlInfoDialog infoDialog = new EditControlInfoDialog(getContext(), true, mLayoutFileName, mInfoData);

		if (title != null && !title.isEmpty()) infoDialog.setTitle(title);

		infoDialog.setOnConfirmClickListener((fileName, controlInfoData) -> {
			try {
				String jsonPath = saveToDirectory(fileName);
				Toast.makeText(getContext(), getContext().getString(R.string.generic_save) + ": " + jsonPath, Toast.LENGTH_SHORT).show();
				if (confirmTask != null) confirmTask.execute();
			} catch (Throwable th) {
				Tools.showError(getContext(), th, true);
			}

			infoDialog.dismiss();
		});
		infoDialog.show();
	}

	public void openSaveDialog() {
		saveDialog(getContext().getString(R.string.generic_save), null);
	}

	public void openSaveAndExitDialog(EditorExitable editorExitable) {
		saveDialog(getContext().getString(R.string.global_save_and_exit),
				Task.runTask(TaskExecutors.getAndroidUI(), () -> {
					editorExitable.exitEditor();
					return null;
				}));
	}

	public void openLoadDialog() {
		SelectControlsDialog dialog = new SelectControlsDialog(getContext(), file -> {
			try {
				loadLayout(file.getAbsolutePath());
			} catch (IOException e) {
				Tools.showError(getContext(), e);
			}
		});
		dialog.show();
	}

	public void openSetDefaultDialog() {
		SelectControlsDialog dialog = new SelectControlsDialog(getContext(), file -> {
			String absolutePath = file.getAbsolutePath();
			try {
				AllSettings.getDefaultCtrl().put(absolutePath).save();
				loadLayout(absolutePath);
			} catch (IOException|JsonSyntaxException e) {
				Tools.showError(getContext(), e);
			}
		});
		dialog.setTitleText(R.string.customctrl_selectdefault);
		dialog.show();
	}

	public void openExitDialog(EditorExitable exitListener) {
		new TipDialog.Builder(getContext())
				.setTitle(R.string.customctrl_editor_exit_title)
				.setMessage(R.string.customctrl_editor_exit_msg)
				.setCancel(R.string.generic_cancel)
				.setConfirm(R.string.generic_confirm)
				.setConfirmClickListener(checked -> exitListener.exitEditor())
				.showDialog();
	}

	public boolean areControlVisible(){
		return mControlVisible;
	}

	/**
	 * Shrinks the loaded layout uniformly when it overflows the current screen,
	 * so a layout authored against a different aspect ratio, resolution or
	 * density never clips. When the layout already fits it is left untouched,
	 * which keeps the in-game overlay identical to what the editor shows.
	 */
	public void fitToScreen() {
		if (mModifiable) return;

		List<ControlInterface> buttons = getButtonChildren();
		if (buttons.isEmpty()) return;

		int screenWidth = CallbackBridge.physicalWidth;
		int screenHeight = CallbackBridge.physicalHeight;
		if (screenWidth <= 0 || screenHeight <= 0) return;

		float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE;
		float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;

		for (ControlInterface button : buttons) {
			if (button instanceof ControlSubButton) continue; // positioned by its drawer
			View view = button.getControlView();
			ViewGroup.LayoutParams params = view.getLayoutParams();
			float width = params != null && params.width > 0 ? params.width : view.getWidth();
			float height = params != null && params.height > 0 ? params.height : view.getHeight();
			if (width <= 0 || height <= 0) continue;

			minX = Math.min(minX, view.getX());
			minY = Math.min(minY, view.getY());
			maxX = Math.max(maxX, view.getX() + width);
			maxY = Math.max(maxY, view.getY() + height);
		}

		float boundsWidth = maxX - minX;
		float boundsHeight = maxY - minY;
		if (minX == Float.MAX_VALUE || boundsWidth <= 0 || boundsHeight <= 0) return;

		float fit = Math.min(screenWidth / boundsWidth, screenHeight / boundsHeight);
		// Already fits: keep the authored geometry so the overlay matches the editor.
		if (fit >= 1f) return;

		float scale = Math.max(0.1f, fit);
		float centerX = (minX + maxX) / 2f;
		float centerY = (minY + maxY) / 2f;
		float screenCenterX = screenWidth / 2f;
		float screenCenterY = screenHeight / 2f;

		for (ControlInterface button : buttons) {
			if (button instanceof ControlSubButton) continue; // positioned by its drawer
			View view = button.getControlView();
			ViewGroup.LayoutParams params = view.getLayoutParams();
			float width = params != null && params.width > 0 ? params.width : view.getWidth();
			float height = params != null && params.height > 0 ? params.height : view.getHeight();
			if (width <= 0 || height <= 0) continue;

			int newWidth = Math.max(1, Math.round(width * scale));
			int newHeight = Math.max(1, Math.round(height * scale));
			float newX = screenCenterX + (view.getX() - centerX) * scale;
			float newY = screenCenterY + (view.getY() - centerY) * scale;

			ViewGroup.LayoutParams newParams = view.getLayoutParams();
			if (newParams == null) newParams = new FrameLayout.LayoutParams(newWidth, newHeight);
			newParams.width = newWidth;
			newParams.height = newHeight;
			view.setLayoutParams(newParams);
			view.setX(newX);
			view.setY(newY);
		}
	}
}
