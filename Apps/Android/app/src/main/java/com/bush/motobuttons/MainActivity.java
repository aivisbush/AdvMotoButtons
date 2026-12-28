package com.bush.motobuttons;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.radiobutton.MaterialRadioButton;
import com.google.android.material.slider.Slider;
import com.google.android.material.textfield.TextInputLayout;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Finds the paired Moto Buttons controller, changes its settings, checks the
 * project site for newer firmware and installs it over Bluetooth; also checks
 * DMD2 and LVM GEO support.
 */
@SuppressLint({"MissingPermission", "SetTextI18n"})
public class MainActivity extends AppCompatActivity {
    private static final int REQUEST_PERMISSION = 1;
    private static final int REQUEST_FILE = 2;
    private static final int BRIGHTNESS_STEP = 5; // percent, the slider's step
    private static final long BRIGHTNESS_SEND_DELAY_MS = 300;
    private static final long RESTART_WAIT_MS = 7000;

    // Buttons and the values they set, in screen order.
    private static final int[] MODE_BUTTONS = {R.id.modeDmd2, R.id.modeOsmand, R.id.modeLocus, R.id.modeMedia};
    private static final int[] MODES = {ControllerState.MODE_DMD2, ControllerState.MODE_OSMAND, ControllerState.MODE_LOCUS, ControllerState.MODE_MEDIA};
    private static final int[] MOUNT_BUTTONS = {R.id.mountTop, R.id.mountLeft, R.id.mountBottom, R.id.mountRight};
    private static final int[] MOUNTS = {ControllerState.BUTTONS_TOP, ControllerState.BUTTONS_LEFT, ControllerState.BUTTONS_BOTTOM, ControllerState.BUTTONS_RIGHT};

    private View mainView, doneView;
    private TextView controllerStatus, compareText, fileText, progressText, statusText, doneText;
    private TextView dmdStatus, dmdHelp, lvmStatus, lvmHelp;
    private LinearProgressIndicator searchProgress, updateProgress;
    private RadioGroup controllerGroup;
    private Button searchButton, updateButton, reinstallButton, dmdButton, lvmButton;
    private LinearLayout cards;
    private MaterialCardView firmwareCard;
    private ColorStateList cardColor;
    private int cardStroke;
    private TextView firmwareTitle, connectedChip, settingsSummary, brightnessText;
    private Slider brightnessSlider;
    private MaterialSwitch screenSwitch;

    private final ExecutorService background = Executors.newSingleThreadExecutor();
    private final Map<String, Controller> controllers = new LinkedHashMap<>();
    private final Deque<BluetoothDevice> probeQueue = new ArrayDeque<>();
    private boolean searching;

    private FirmwareFile localFirmware;   // chosen with "Use a .bin file"
    private Map<String, RemoteFirmware.Channels> releases; // latest per board on the project site
    private boolean wantBeta; // "Beta firmware" menu switch
    private String remoteError;
    private boolean downloading;
    private FirmwareUpdate ota;
    private ConfigClient configClient; // the request on its way to the controller
    private final Deque<Request> requests = new ArrayDeque<>(); // waiting for it
    private String busyText; // saving a name or ID, restarting: the controls wait
    private String message = ""; // under the Controller title
    private boolean settingsOpen, advancedOpen;
    private boolean showingState; // the controls are being set, not touched
    private Runnable sendBrightness; // set while the slider moves

    private static final class Request {
        final Controller controller;
        final String key; // a newer request with the same key replaces a waiting one
        final byte[] command;
        final boolean restarts;
        final ConfigClient.Callback callback;

        Request(Controller controller, String key, byte[] command, boolean restarts, ConfigClient.Callback callback) {
            this.controller = controller;
            this.key = key;
            this.command = command;
            this.restarts = restarts;
            this.callback = callback;
        }
    }

    private static final class Controller {
        final BluetoothDevice device;
        final String name;
        final String version;
        final String board;
        final String model;
        final boolean canUpdate; // has the Bluetooth update service
        final boolean canConfigure; // ID and name
        final boolean canSet; // the other settings
        ControllerState state; // null until read
        String stateError;

        Controller(BluetoothDevice device, String name, ControllerProbe.Result result) {
            this.device = device;
            this.name = name == null ? "" : name;
            this.version = result.version;
            this.board = result.board;
            this.model = result.model == null ? "" : result.model;
            this.canUpdate = result.canUpdate;
            this.canConfigure = result.canConfigure;
            this.canSet = result.canSet;
        }

        /** The ID is the last word of the model name; empty when not set. */
        String id() {
            String last = model.substring(model.lastIndexOf(' ') + 1);
            return !canConfigure || last.equals(Protocol.ID_UNSET) ? "" : last;
        }

        String modelName() {
            int end = model.lastIndexOf(' ');
            return canConfigure && end > 0 ? model.substring(0, end) : model;
        }

        String defaultName() {
            return modelName() + id();
        }

        boolean isDmdRemote() {
            return name.contains(Protocol.DMD_NAME);
        }

        boolean hasScreen() {
            return Board.hasScreen(board);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        mainView = findViewById(R.id.mainView);
        doneView = findViewById(R.id.doneView);
        controllerStatus = findViewById(R.id.controllerStatus);
        searchProgress = findViewById(R.id.searchProgress);
        controllerGroup = findViewById(R.id.controllerGroup);
        searchButton = findViewById(R.id.searchButton);
        compareText = findViewById(R.id.compareText);
        fileText = findViewById(R.id.fileText);
        updateProgress = findViewById(R.id.updateProgress);
        progressText = findViewById(R.id.progressText);
        updateButton = findViewById(R.id.updateButton);
        statusText = findViewById(R.id.statusText);
        dmdStatus = findViewById(R.id.dmdStatus);
        dmdHelp = findViewById(R.id.dmdHelp);
        dmdButton = findViewById(R.id.dmdButton);
        lvmStatus = findViewById(R.id.lvmStatus);
        lvmHelp = findViewById(R.id.lvmHelp);
        lvmButton = findViewById(R.id.lvmButton);
        doneText = findViewById(R.id.doneText);
        cards = findViewById(R.id.cards);
        firmwareCard = findViewById(R.id.firmwareCard);
        cardColor = firmwareCard.getCardBackgroundColor();
        cardStroke = firmwareCard.getStrokeWidth();
        firmwareTitle = findViewById(R.id.firmwareTitle);
        reinstallButton = findViewById(R.id.reinstallButton);
        connectedChip = findViewById(R.id.connectedChip);
        settingsSummary = findViewById(R.id.settingsSummary);
        brightnessText = findViewById(R.id.brightnessText);
        brightnessSlider = findViewById(R.id.brightnessSlider);
        screenSwitch = findViewById(R.id.screenSwitch);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setSubtitle(getString(R.string.subtitle) + "  ·  v" + BuildConfig.VERSION_NAME);
        toolbar.inflateMenu(R.menu.main);
        wantBeta = getPreferences(MODE_PRIVATE).getBoolean("beta", false);
        toolbar.getMenu().findItem(R.id.action_beta).setChecked(wantBeta);
        toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_use_file) {
                chooseFile();
                return true;
            }
            if (item.getItemId() == R.id.action_beta) {
                wantBeta = !item.isChecked();
                item.setChecked(wantBeta);
                getPreferences(MODE_PRIVATE).edit().putBoolean("beta", wantBeta).apply();
                refresh();
                return true;
            }
            return false;
        });
        searchButton.setOnClickListener(v -> startSearch());
        findViewById(R.id.nameButton).setOnClickListener(v -> askName());
        findViewById(R.id.idButton).setOnClickListener(v -> askId());
        updateButton.setOnClickListener(v -> confirmUpdate());
        reinstallButton.setOnClickListener(v -> confirmUpdate());
        controllerGroup.setOnCheckedChangeListener((group, id) -> {
            refresh();
            loadState();
        });
        setUpControls();
        findViewById(R.id.closeButton).setOnClickListener(v -> finishAndRemoveTask());
        findViewById(R.id.removeButton).setOnClickListener(v -> removeThisApp());

        if (!hasBluetoothPermission())
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, REQUEST_PERMISSION);
        checkForUpdate();
        startSearch();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshDmdCard(); // the user may come back from Settings or the installer
        refreshLvmCard();
    }

    /* ---------------------------- controllers --------------------------- */

    private boolean hasBluetoothPermission() {
        return Build.VERSION.SDK_INT < 31
            || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQUEST_PERMISSION && hasBluetoothPermission())
            startSearch();
    }

    private void startSearch() {
        if (!hasBluetoothPermission()) {
            showMessage("Allow nearby devices access to find the controller.");
            return;
        }
        BluetoothManager manager = getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            showMessage("Turn Bluetooth on, then search again.");
            return;
        }
        if (searching || busyText != null || configClient != null || ota != null || downloading)
            return;

        searching = true;
        controllers.clear();
        controllerGroup.removeAllViews();
        probeQueue.clear();
        // Controllers are LE peripherals (generic HID class); connected ones first.
        List<BluetoothDevice> connected = manager.getConnectedDevices(BluetoothProfile.GATT);
        for (BluetoothDevice device : adapter.getBondedDevices()) {
            if (device.getType() == BluetoothDevice.DEVICE_TYPE_CLASSIC || !isPeripheral(device))
                continue;
            if (connected.contains(device))
                probeQueue.addFirst(device);
            else
                probeQueue.addLast(device);
        }
        message = "";
        refresh();
        probeNext();
    }

    private static boolean isPeripheral(BluetoothDevice device) {
        BluetoothClass cls = device.getBluetoothClass();
        if (cls == null)
            return true;
        int major = cls.getMajorDeviceClass();
        return major == BluetoothClass.Device.Major.PERIPHERAL || major == BluetoothClass.Device.Major.UNCATEGORIZED;
    }

    private void probeNext() {
        BluetoothDevice next = probeQueue.poll();
        if (next == null) {
            searchFinished();
            return;
        }
        ControllerProbe.probe(this, next, (device, result) -> {
            if (result.isController)
                addController(device, result);
            probeNext();
        });
    }

    private void searchFinished() {
        searching = false;
        showMessage(controllers.isEmpty()
            ? "No controller found. Switch it on and pair it: Bluetooth settings > Scan > tap it > Pair."
            : controllers.size() == 1 ? "" : "Choose the one to set up or update:");
        loadState();
    }

    private void addController(BluetoothDevice device, ControllerProbe.Result result) {
        Controller controller = new Controller(device, result.name != null ? result.name : device.getName(), result);
        controllers.put(device.getAddress(), controller);
        MaterialRadioButton button = new MaterialRadioButton(this);
        button.setId(View.generateViewId());
        button.setTag(device.getAddress());
        button.setText((controller.canConfigure ? "ID " + shownId(controller) : controller.name)
            + "\n" + Board.displayName(controller.board));
        controllerGroup.addView(button);
        if (controllers.size() == 1)
            button.setChecked(true);
        refresh();
    }

    private static String shownId(Controller controller) {
        return controller.id().isEmpty() ? Protocol.ID_UNSET : controller.id();
    }

    private void showMessage(String text) {
        message = text;
        refresh();
    }

    private Controller selectedController() {
        View checked = controllerGroup.findViewById(controllerGroup.getCheckedRadioButtonId());
        return checked == null ? null : controllers.get((String) checked.getTag());
    }

    private void refresh() {
        refreshControllerCard();
        refreshUpdateCard();
        refreshDmdCard();
    }

    private void refreshControllerCard() {
        Controller controller = selectedController();
        boolean busy = searching || busyText != null || ota != null || downloading;
        String text = busyText != null ? busyText : searching ? "Looking for your controller..." : message;
        controllerStatus.setText(text);
        show(controllerStatus, !text.isEmpty());
        show(searchProgress, searching || busyText != null);
        searchButton.setEnabled(!busy && configClient == null);
        show(connectedChip, controller != null && !searching);
        connectedChip.setText(controllers.size() > 1 ? controllers.size() + " found" : "Connected");
        show(controllerGroup, controllers.size() > 1);
        for (int i = 0; i < controllerGroup.getChildCount(); i++)
            controllerGroup.getChildAt(i).setEnabled(!busy);

        show(findViewById(R.id.details), controller != null);
        show(findViewById(R.id.settingsSection), controller != null && controller.canConfigure && !searching);
        if (controller == null)
            return;
        showDetail(R.id.nameRow, R.id.nameValue, controller.name);
        showDetail(R.id.modelRow, R.id.modelValue, controller.modelName());
        showDetail(R.id.idRow, R.id.idValue, controller.canConfigure ? shownId(controller) : "");
        showDetail(R.id.boardRow, R.id.boardValue, Board.displayName(controller.board));
        showDetail(R.id.versionRow, R.id.versionValue, controller.version);

        ControllerState state = controller.state;
        String summary = !controller.canSet ? "Update the firmware to change more settings here."
            : controller.stateError != null ? "Could not read the settings: " + controller.stateError + "."
            : state == null ? "Reading..."
            : state.modeName() + "  ·  " + brightnessSummary(controller) + "  ·  " + state.mountingName();
        settingsSummary.setText(summary);
        show(settingsSummary, !settingsOpen || state == null);
        show(findViewById(R.id.settingsContent), settingsOpen);
        show(findViewById(R.id.valuesContent), state != null);
        show(findViewById(R.id.advancedContent), advancedOpen);
        findViewById(R.id.settingsArrow).setRotation(settingsOpen ? 180 : 0);
        findViewById(R.id.advancedArrow).setRotation(advancedOpen ? 180 : 0);
        enableAll(findViewById(R.id.settingsContent), !busy);
        if (state != null)
            showState(controller, !busy);
    }

    private static void show(View view, boolean visible) {
        view.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void showDetail(int row, int value, String text) {
        show(findViewById(row), !text.isEmpty());
        ((TextView) findViewById(value)).setText(text);
    }

    private static void enableAll(View view, boolean enabled) {
        view.setEnabled(enabled);
        if (view instanceof ViewGroup) {
            for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
                enableAll(((ViewGroup) view).getChildAt(i), enabled);
        }
    }

    private static String brightnessSummary(Controller controller) {
        int percent = controller.state.brightnessPercent();
        if (controller.hasScreen())
            return controller.state.screenOn ? "screen " + percent + "%" : "screen off";
        return percent == 0 ? "LED off" : "LED " + percent + "%";
    }

    private void showState(Controller controller, boolean enabled) {
        ControllerState state = controller.state;
        boolean screen = controller.hasScreen();
        showingState = true;
        MaterialButtonToggleGroup modes = findViewById(R.id.modeGroup);
        for (int i = 0; i < MODES.length; i++) {
            MaterialButton button = findViewById(MODE_BUTTONS[i]);
            if (state.mode == MODES[i])
                modes.check(MODE_BUTTONS[i]);
            // The dot is the LED colour of the mode.
            if (screen)
                button.setIcon(null);
            else if (button.getIcon() == null)
                button.setIconResource(R.drawable.dot);
        }
        for (int i = 0; i < MOUNTS.length; i++)
            ((MaterialButton) findViewById(MOUNT_BUTTONS[i])).setChecked(state.orientation == MOUNTS[i]);

        ((TextView) findViewById(R.id.brightnessLabel)).setText(screen ? R.string.screen : R.string.led);
        show(screenSwitch, screen);
        screenSwitch.setChecked(state.screenOn);
        brightnessSlider.setEnabled(enabled && (!screen || state.screenOn));
        if (sendBrightness == null) {
            // The slider accepts whole steps only; the controller's buttons may set values in between.
            int lowest = screen ? BRIGHTNESS_STEP : 0;
            int percent = state.brightnessPercent();
            int step = Math.round(percent / (float) BRIGHTNESS_STEP) * BRIGHTNESS_STEP;
            brightnessSlider.setValueFrom(lowest);
            brightnessSlider.setValue(Math.max(lowest, Math.min(100, step)));
            brightnessText.setText(percent == 0 ? "Off" : percent + "%");
        }
        showingState = false;
    }

    private void setUpControls() {
        findViewById(R.id.settingsHeader).setOnClickListener(v -> {
            settingsOpen = !settingsOpen;
            refresh();
        });
        findViewById(R.id.advancedHeader).setOnClickListener(v -> {
            advancedOpen = !advancedOpen;
            refresh();
        });
        for (int i = 0; i < MODES.length; i++) {
            int mode = MODES[i];
            findViewById(MODE_BUTTONS[i]).setOnClickListener(v -> setValue(Protocol.SET_MODE, mode, state -> state.mode = mode));
        }
        for (int i = 0; i < MOUNTS.length; i++) {
            int mount = MOUNTS[i];
            findViewById(MOUNT_BUTTONS[i]).setOnClickListener(v ->
                setValue(Protocol.SET_ORIENTATION, mount, state -> state.orientation = mount));
        }
        screenSwitch.setOnCheckedChangeListener((v, on) -> {
            if (!showingState)
                setValue(Protocol.SET_SCREEN, on ? 1 : 0, state -> state.screenOn = on);
        });
        brightnessSlider.addOnChangeListener((slider, value, fromUser) -> {
            if (!fromUser)
                return;
            int percent = Math.round(value);
            brightnessText.setText(percent == 0 ? "Off" : percent + "%");
            Controller controller = selectedController();
            if (sendBrightness != null)
                slider.removeCallbacks(sendBrightness);
            sendBrightness = () -> {
                sendBrightness = null;
                if (controller == null || controller != selectedController() || controller.state == null)
                    return;
                controller.state.setBrightnessPercent(percent);
                setValue(Protocol.SET_BRIGHTNESS, controller.state.brightness, state -> { });
            };
            slider.postDelayed(sendBrightness, BRIGHTNESS_SEND_DELAY_MS);
        });
        findViewById(R.id.defaultsButton).setOnClickListener(v -> askDefaults());
        findViewById(R.id.restartButton).setOnClickListener(v -> askRestart());
        findViewById(R.id.resetButton).setOnClickListener(v -> askFactoryReset());
    }

    /* ------------------------- controller requests ---------------------- */

    private void enqueue(Request request) {
        requests.removeIf(waiting -> waiting.controller == request.controller && waiting.key.equals(request.key));
        requests.add(request);
        nextRequest();
    }

    private void nextRequest() {
        if (configClient != null)
            return;
        Request request = requests.poll();
        if (request == null) {
            refresh();
            return;
        }
        configClient = ConfigClient.send(this, request.controller.device, request.command, request.restarts, (error, state) -> {
            configClient = null;
            request.callback.onResult(error, state);
            nextRequest();
        });
        refresh();
    }

    private void loadState() {
        Controller controller = selectedController();
        if (controller == null || !controller.canSet || controller.state != null || searching || ota != null || downloading)
            return;
        controller.stateError = null;
        enqueue(new Request(controller, "state", new byte[]{Protocol.CMD_GET_STATE}, false, (error, state) -> {
            controller.state = state;
            controller.stateError = error != null ? error : state == null ? "no answer" : null;
        }));
    }

    private interface StateChange {
        void apply(ControllerState state);
    }

    /** Shows the new value at once and sends it; the controller's answer has the last word. */
    private void setValue(byte setting, int value, StateChange change) {
        Controller controller = selectedController();
        if (controller == null || controller.state == null)
            return;
        change.apply(controller.state);
        byte[] command = {Protocol.CMD_SET_VALUE, setting, (byte) value};
        enqueue(new Request(controller, "set" + setting, command, false, (error, state) -> {
            if (error != null) {
                message = "Setting not changed: " + error + ".";
                controller.state = null;
                loadState();
            } else if (requests.isEmpty() && sendBrightness == null && state != null) {
                controller.state = state;
                message = controllers.size() > 1 ? "Choose the one to set up or update:" : "";
            }
        }));
    }

    /** Runs one request with the controls blocked; done gets the error or null. */
    private void runBlocking(Controller controller, String text, byte[] command, boolean restarts, Done done) {
        if (busyText != null || searching || ota != null || downloading)
            return;
        busyText = text;
        enqueue(new Request(controller, "blocking", command, restarts, (error, state) -> {
            busyText = null;
            done.run(error);
        }));
    }

    private interface Done {
        void run(String error);
    }

    private static byte[] action(byte action) {
        return new byte[]{Protocol.CMD_ACTION, action};
    }

    private void askDefaults() {
        Controller controller = selectedController();
        if (controller == null)
            return;
        new MaterialAlertDialogBuilder(this)
            .setTitle("Restore defaults?")
            .setMessage((controller.hasScreen()
                ? "Mode goes back to DMD2, the screen on at full brightness and mounting to buttons on the right."
                : "Mode goes back to DMD2, brightness to full and mounting to buttons on the right.")
                + "\n\nThe name, ID and paired phones stay.")
            .setPositiveButton("Restore", (d, w) -> runBlocking(controller, "Restoring defaults...", action(Protocol.ACTION_DEFAULTS), false, error -> {
                message = error == null ? "" : "Defaults not restored: " + error + ".";
                controller.state = null;
                loadState();
            }))
            .setNegativeButton(R.string.cancel, null)
            .show();
    }

    private void askRestart() {
        Controller controller = selectedController();
        if (controller == null)
            return;
        new MaterialAlertDialogBuilder(this)
            .setTitle("Restart the controller?")
            .setMessage("The buttons stop working for a few seconds, then the controller connects again by itself.\n\nAll settings stay.")
            .setPositiveButton(R.string.restart, (d, w) -> runBlocking(controller, "Restarting...", action(Protocol.ACTION_RESTART), true, error -> {
                if (error != null) {
                    message = "Not restarted: " + error + ".";
                    return;
                }
                busyText = "Restarting..."; // until it is back
                mainView.postDelayed(() -> {
                    busyText = null;
                    if (!isDestroyed())
                        startSearch();
                }, RESTART_WAIT_MS);
            }))
            .setNegativeButton(R.string.cancel, null)
            .show();
    }

    private void askFactoryReset() {
        Controller controller = selectedController();
        if (controller == null)
            return;
        String name = controller.canSet ? controller.defaultName() : Protocol.DMD_NAME;
        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
            .setTitle("Factory reset?")
            .setMessage("This clears the mode, brightness, mounting and all paired phones. The Bluetooth name goes back to " + name
                + ". The controller ID stays.\n\nAfterwards, forget the controller in Bluetooth settings and pair it again. "
                + "If you use DMD2, enable DMD2 support again too.")
            .setPositiveButton("Reset", (d, w) -> runBlocking(controller, "Resetting...", action(Protocol.ACTION_FACTORY_RESET), true, error -> {
                if (error != null) {
                    message = "Not reset: " + error + ".";
                    return;
                }
                controllers.clear();
                controllerGroup.removeAllViews();
                message = "Factory reset done. Forget the controller in Bluetooth settings, then pair it again.";
                showPairAgain("Factory reset done", "Forget the controller in Bluetooth settings, then scan and pair " + name + ".");
            }))
            .setNegativeButton(R.string.cancel, null)
            .show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(MaterialColors.getColor(mainView, com.google.android.material.R.attr.colorError));
    }

    private void showPairAgain(String title, String text) {
        new MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage(text)
            .setPositiveButton("Bluetooth settings", (d, w) -> startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)))
            .setNegativeButton("Later", null)
            .show();
    }

    private void askId() {
        Controller controller = selectedController();
        if (controller == null)
            return;
        View view = getLayoutInflater().inflate(R.layout.dialog_set_id, null);
        TextView idText = view.findViewById(R.id.idText);
        TextView passwordText = view.findViewById(R.id.passwordText);
        idText.setText(controller.id());
        if (controller.canSet)
            ((TextView) view.findViewById(R.id.idAbout)).append("\n\n" + getString(R.string.id_about_name, controller.modelName()));
        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.change_id)
            .setView(view)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.cancel, null)
            .show();
        // Set here so that a bad ID keeps the dialog open.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String id = idText.getText().toString().trim();
            if (!id.matches(Protocol.ID_PATTERN)) {
                ((TextInputLayout) view.findViewById(R.id.idLayout)).setError(getString(R.string.controller_id_help));
                return;
            }
            dialog.dismiss();
            boolean nameFollows = controller.canSet && controller.name.equals(controller.defaultName()) && !id.equals(controller.id());
            byte[] command = ConfigClient.setId(passwordText.getText().toString(), id);
            runBlocking(controller, "Saving...", command, false, error -> {
                if (error != null) {
                    message = "ID not changed: " + error + ".";
                    return;
                }
                startSearch(); // reads the new value back
                if (nameFollows)
                    showNameSaved(controller.modelName() + id);
            });
        });
    }

    private void askName() {
        Controller controller = selectedController();
        if (controller == null)
            return;
        View view = getLayoutInflater().inflate(R.layout.dialog_set_name, null);
        RadioGroup group = view.findViewById(R.id.nameGroup);
        TextInputLayout nameLayout = view.findViewById(R.id.nameLayout);
        TextView nameText = view.findViewById(R.id.nameText);
        ((TextView) view.findViewById(R.id.nameDefault)).setText(getString(R.string.name_default, controller.defaultName()));
        ((TextView) view.findViewById(R.id.nameDmd)).setText(getString(R.string.name_dmd, Protocol.DMD_NAME));
        nameText.setText(controller.name);
        group.setOnCheckedChangeListener((g, id) -> show(nameLayout, id == R.id.nameCustom));
        group.check(controller.name.equals(Protocol.DMD_NAME) ? R.id.nameDmd
            : controller.name.equals(controller.defaultName()) ? R.id.nameDefault : R.id.nameCustom);
        show(nameLayout, group.getCheckedRadioButtonId() == R.id.nameCustom);
        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.change_name)
            .setView(view)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.cancel, null)
            .show();
        // Set here so that a bad name keeps the dialog open.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int choice = group.getCheckedRadioButtonId();
            String name = choice == R.id.nameDefault ? controller.defaultName()
                : choice == R.id.nameDmd ? Protocol.DMD_NAME : nameText.getText().toString().trim();
            if (!name.matches(Protocol.NAME_PATTERN)) {
                nameLayout.setError("1 to 29 plain letters, digits and signs");
                return;
            }
            dialog.dismiss();
            saveName(controller, name);
        });
    }

    private void saveName(Controller controller, String name) {
        // Saved as "default", the name follows later ID changes. Firmware 2.5.3 has another default.
        boolean asDefault = controller.canSet && name.equals(controller.defaultName());
        runBlocking(controller, "Saving...", ConfigClient.setName(asDefault ? "" : name), false, error -> {
            if (error != null) {
                message = "Name not changed: " + error + ".";
                return;
            }
            startSearch(); // reads the new value back
            showNameSaved(name);
        });
    }

    private void showNameSaved(String name) {
        showPairAgain("Name saved", "The controller is now " + name + ". The phone keeps the old name until you pair again: "
            + "forget the controller in Bluetooth settings, wait 90 seconds, then scan and pair it.");
    }

    /* ------------------------------ firmware ---------------------------- */

    private void checkForUpdate() {
        background.execute(() -> {
            Map<String, RemoteFirmware.Channels> latest = null;
            String error = null;
            try {
                latest = RemoteFirmware.fetchLatest();
            } catch (Exception e) {
                error = e.getMessage();
            }
            Map<String, RemoteFirmware.Channels> found = latest;
            String failure = error;
            runOnUiThread(() -> {
                releases = found;
                remoteError = failure;
                refresh();
            });
        });
    }

    private void chooseFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, REQUEST_FILE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_FILE || resultCode != RESULT_OK || data == null || data.getData() == null)
            return;
        Uri uri = data.getData();
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            setLocalFirmware(readAll(in), displayName(uri));
        } catch (Exception e) {
            statusText.setText("Could not read the file: " + e.getMessage());
        }
    }

    private void setLocalFirmware(byte[] bytes, String name) {
        String[] error = new String[1];
        FirmwareFile file = FirmwareFile.parse(bytes, name, error);
        if (file == null) {
            statusText.setText(error[0]);
            return;
        }
        localFirmware = file;
        statusText.setText("");
        refresh();
    }

    private String displayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst())
                return cursor.getString(0);
        } catch (Exception ignored) {
        }
        return uri.getLastPathSegment();
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) > 0)
            out.write(buffer, 0, n);
        return out.toByteArray();
    }

    /** The site's latest release for this controller's board, or null. */
    private RemoteFirmware releaseFor(Controller controller) {
        RemoteFirmware.Channels channels = controller == null || releases == null ? null : releases.get(controller.board);
        return channels == null ? null : channels.pick(wantBeta);
    }

    /** Version the update would install: a chosen file wins over the site. */
    private String targetVersion(Controller controller) {
        if (localFirmware != null)
            return localFirmware.version;
        RemoteFirmware release = releaseFor(controller);
        return release != null ? release.version : null;
    }

    /* ------------------------------- update ----------------------------- */

    private void refreshUpdateCard() {
        Controller controller = selectedController();
        boolean busy = ota != null || downloading;
        updateButton.setEnabled(configClient == null && busyText == null);
        reinstallButton.setEnabled(updateButton.isEnabled());
        reinstallButton.setVisibility(View.GONE);
        show(progressText, busy);
        if (!busy)
            showUpdateAvailable(false);
        if (controller != null && !controller.canUpdate && !busy) {
            fileText.setText(Board.displayName(controller.board));
            compareText.setText("Controller firmware v" + controller.version
                + ". Bluetooth updates are not available for this board yet; update it over USB.");
            updateButton.setVisibility(View.GONE);
            return;
        }
        RemoteFirmware release = releaseFor(controller);
        String target = targetVersion(controller);
        boolean haveTarget = localFirmware != null || release != null;
        String board = controller == null ? "" : Board.displayName(controller.board) + "  ·  ";
        fileText.setText(localFirmware != null ? "File: " + localFirmware.name
            : release != null ? board + (release.isBeta() ? "Latest beta: v" : "Latest release: v") + release.version
            : remoteError != null ? "Could not check for updates (" + remoteError + ")."
            : releases == null ? "Checking for updates..."
            : controller != null ? board + "No release published for this board yet." : "");
        if (busy)
            return;

        updateButton.setVisibility(View.GONE);
        if (controller == null) {
            compareText.setText(searching ? "Waiting for the controller..." : "Connect the controller to check its firmware.");
            return;
        }
        if (localFirmware != null && !localFirmware.fitsBoard(controller.board)) {
            compareText.setText("This file is for " + Board.displayName(localFirmware.board)
                + ", but the controller is " + Board.displayName(controller.board) + ".");
            return;
        }
        if (!haveTarget) {
            compareText.setText("Controller firmware v" + controller.version + ".");
            return;
        }
        int cmp = target == null ? -1 : FirmwareFile.compareVersions(controller.version, target);
        if (cmp < 0) {
            compareText.setText(target == null ? "Controller v" + controller.version + ". The file's version is unknown."
                : "v" + controller.version + "  →  v" + target);
            if (target != null) {
                showUpdateAvailable(true);
                fileText.setText((localFirmware != null ? fileText.getText() + "\n" : "")
                    + "Takes about a minute and a half. Your settings stay.");
            }
            updateButton.setText(target == null ? getString(R.string.update_firmware) : "Update to v" + target);
            updateButton.setVisibility(View.VISIBLE);
        } else if (cmp == 0) {
            compareText.setText("Up to date (v" + controller.version + ").");
            reinstallButton.setText("Reinstall v" + target);
            reinstallButton.setVisibility(View.VISIBLE);
        } else {
            compareText.setText("Controller v" + controller.version + " is newer than v" + target + ".");
            if (localFirmware != null) {
                updateButton.setText("Install older v" + target);
                updateButton.setVisibility(View.VISIBLE);
            }
        }
    }

    /** An available update stands out at the top; otherwise the card sits below the controller. */
    private void showUpdateAvailable(boolean available) {
        firmwareTitle.setText(available ? "Firmware update available" : getString(R.string.firmware_update));
        compareText.setTextSize(TypedValue.COMPLEX_UNIT_SP, available ? 22 : 16);
        firmwareCard.setCardBackgroundColor(available
            ? ColorStateList.valueOf(MaterialColors.getColor(firmwareCard, com.google.android.material.R.attr.colorPrimaryContainer)) : cardColor);
        firmwareCard.setStrokeWidth(available ? 0 : cardStroke);
        int place = available ? 0 : 1;
        if (cards.indexOfChild(firmwareCard) != place) {
            cards.removeView(firmwareCard);
            cards.addView(firmwareCard, place);
        }
    }

    private void confirmUpdate() {
        Controller controller = selectedController();
        if (controller == null)
            return;
        String target = targetVersion(controller);
        new MaterialAlertDialogBuilder(this)
            .setTitle("Update firmware?")
            .setMessage("Install " + (target == null ? "the firmware" : "v" + target) + " on " + controller.name
                + (controller.id().isEmpty() ? "" : " (ID " + controller.id() + ")")
                + "?\n\nKeep the phone close and the controller powered until it restarts, about a minute and a half.")
            .setPositiveButton("Update", (d, w) -> {
                if (localFirmware != null)
                    startUpdate(controller, localFirmware);
                else
                    downloadAndUpdate(controller);
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void downloadAndUpdate(Controller controller) {
        RemoteFirmware remote = releaseFor(controller);
        if (remote == null)
            return;
        downloading = true;
        updateButton.setVisibility(View.GONE);
        updateProgress.setVisibility(View.VISIBLE);
        updateProgress.setIndeterminate(true);
        progressText.setText("Downloading v" + remote.version + "...");
        refresh();
        background.execute(() -> {
            FirmwareFile file = null;
            String error = null;
            try {
                file = remote.download();
            } catch (Exception e) {
                error = e.getMessage();
            }
            FirmwareFile downloaded = file;
            String failure = error;
            runOnUiThread(() -> {
                downloading = false;
                updateProgress.setIndeterminate(false);
                if (downloaded == null) {
                    updateProgress.setVisibility(View.GONE);
                    progressText.setText("");
                    statusText.setText("Download failed: " + failure);
                    refresh();
                } else {
                    startUpdate(controller, downloaded);
                }
            });
        });
    }

    private void startUpdate(Controller controller, FirmwareFile firmware) {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        updateButton.setVisibility(View.GONE);
        updateProgress.setVisibility(View.VISIBLE);
        updateProgress.setIndeterminate(false);
        updateProgress.setProgressCompat(0, false);
        progressText.setText("");
        statusText.setText("");
        String version = firmware.version;
        FirmwareUpdate.Listener listener = new FirmwareUpdate.Listener() {
            @Override
            public void onProgress(int sent, int total) {
                int percent = (int) (100L * sent / total);
                updateProgress.setProgressCompat(percent, true);
                progressText.setText("Sending  " + sent / 1024 + " / " + total / 1024 + " KB");
            }

            @Override
            public void onStatus(String text) {
                progressText.setText(text);
            }

            @Override
            public void onFinished(boolean success, String message) {
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                ota = null;
                updateProgress.setVisibility(View.GONE);
                progressText.setText("");
                if (success) {
                    showDone(controller.name, version);
                } else {
                    statusText.setText(message);
                    refresh();
                }
            }
        };
        ota = firmware.dfuPackage
            ? new NrfDfuClient(this, controller.device, firmware.bytes, listener)
            : new OtaClient(this, controller.device, firmware.bytes, listener);
        refresh();
        ota.start();
    }

    private void showDone(String name, String version) {
        doneText.setText(name + (version == null ? " has the new firmware" : " now runs v" + version)
            + ".\nIt restarts by itself and reconnects in a few seconds.");
        mainView.setVisibility(View.GONE);
        doneView.setVisibility(View.VISIBLE);
    }

    private void removeThisApp() {
        startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + getPackageName())));
    }

    /* ------------------------------ DMD2 -------------------------------- */

    private void refreshDmdCard() {
        Controller controller = selectedController();
        dmdButton.setEnabled(true);
        if (controller != null && controller.canConfigure && !controller.isDmdRemote()) {
            dmdStatus.setText("Off. DMD2 finds the controller only under the name " + Protocol.DMD_NAME + ".");
            show(dmdHelp, false);
            dmdButton.setText("Enable DMD2 support");
            dmdButton.setOnClickListener(v -> askDmd(controller));
            dmdButton.setEnabled(!searching && busyText == null && ota == null && !downloading);
            dmdButton.setVisibility(View.VISIBLE);
            return;
        }
        show(dmdHelp, true);
        switch (DmdSupport.state(this)) {
            case NOT_INSTALLED:
                dmdStatus.setText("DMD Manage is not installed.");
                dmdHelp.setText("Only needed to use the controller as a DMD Remote in DMD2. Install it from THORK Racing's page.");
                dmdButton.setText("Get DMD Manage");
                dmdButton.setOnClickListener(v -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(DmdSupport.DOWNLOAD_PAGE))));
                dmdButton.setVisibility(View.VISIBLE);
                break;
            case ACCESSIBILITY_OFF:
                dmdStatus.setText("DMD Manage is installed but not switched on.");
                dmdHelp.setText("Accessibility > Installed apps > Manage > On. If Android says \"Restricted setting\": App info > ⋮ > Allow restricted settings, then try again.");
                dmdButton.setText("Open accessibility settings");
                dmdButton.setOnClickListener(v -> new MaterialAlertDialogBuilder(this)
                    .setTitle("Switch on DMD Manage")
                    .setMessage("1. In Accessibility, open Installed apps > Manage and switch it on.\n\n"
                        + "2. If Android says \"Restricted setting\", tap OK, then App info > ⋮ (top right) > Allow restricted settings, and switch it on again. The ⋮ entry appears only after that message.")
                    .setPositiveButton("Accessibility", (d, w) -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)))
                    .setNeutralButton("App info", (d, w) -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + DmdSupport.PACKAGE))))
                    .show());
                dmdButton.setVisibility(View.VISIBLE);
                break;
            default:
                dmdStatus.setText("Ready. DMD2 sees the controller as DMD Remote 3.");
                dmdHelp.setText("");
                dmdButton.setVisibility(View.GONE);
                break;
        }
    }

    private void askDmd(Controller controller) {
        new MaterialAlertDialogBuilder(this)
            .setTitle("Enable DMD2 support?")
            .setMessage("The Bluetooth name changes from " + controller.name + " to " + Protocol.DMD_NAME
                + ".\n\nAfterwards, forget the controller in Bluetooth settings and pair it again.")
            .setPositiveButton("Enable", (d, w) -> saveName(controller, Protocol.DMD_NAME))
            .setNegativeButton(R.string.cancel, null)
            .show();
    }

    /* ------------------------------ LVM GEO ----------------------------- */

    private void refreshLvmCard() {
        switch (LvmGeoService.state(this)) {
            case NOT_INSTALLED:
                lvmStatus.setText("LVM GEO is not installed.");
                lvmHelp.setText("Only needed to use the controller with LVM GEO.");
                lvmButton.setVisibility(View.GONE);
                break;
            case SERVICE_OFF:
                lvmStatus.setText("Button C does not centre the map yet.");
                lvmHelp.setText("LVM GEO has no key for its GPS button. Switch on Moto Buttons for LVM GEO in Accessibility "
                    + "and button C presses it for you. Use the controller in OsmAnd mode.");
                lvmButton.setText("Open accessibility settings");
                lvmButton.setOnClickListener(v -> new MaterialAlertDialogBuilder(this)
                    .setTitle("Switch on Moto Buttons for LVM GEO")
                    .setMessage("1. In Accessibility, open Installed apps > Moto Buttons for LVM GEO and switch it on.\n\n"
                        + "2. If Android says \"Restricted setting\", tap OK, then App info > ⋮ (top right) > Allow restricted settings, and switch it on again. The ⋮ entry appears only after that message.")
                    .setPositiveButton("Accessibility", (d, w) -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)))
                    .setNeutralButton("App info", (d, w) -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName()))))
                    .show());
                lvmButton.setVisibility(View.VISIBLE);
                break;
            default:
                lvmStatus.setText("Ready. In OsmAnd mode, button C centres LVM GEO's map on your position.");
                lvmHelp.setText("Keep this app installed: removing it switches this off.");
                lvmButton.setVisibility(View.GONE);
                break;
        }
    }

    @Override
    protected void onDestroy() {
        if (ota != null)
            ota.cancel();
        if (configClient != null)
            configClient.cancel();
        background.shutdownNow();
        super.onDestroy();
    }
}
