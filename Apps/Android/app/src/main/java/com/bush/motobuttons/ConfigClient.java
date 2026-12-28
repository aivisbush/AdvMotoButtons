package com.bush.motobuttons;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/** Sends one settings command to the controller and waits for its answer. */
@SuppressLint("MissingPermission")
final class ConfigClient {
    interface Callback {
        /** error is null on success; state is null when the answer has none. */
        void onResult(String error, ControllerState state);
    }

    private static final long TIMEOUT_MS = 10000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final byte[] command;
    private final Callback callback;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic control;
    private boolean finished;
    // Android may report the MTU and the services more than once.
    private boolean discovering;
    private boolean commandSent;

    private final boolean restarts;
    private boolean commandWritten;

    private ConfigClient(byte[] command, boolean restarts, Callback callback) {
        this.command = command;
        this.restarts = restarts;
        this.callback = callback;
    }

    /** An empty id clears it; the controller checks the password. */
    static byte[] setId(String password, String id) {
        byte[] secret = password.getBytes(StandardCharsets.UTF_8);
        byte[] value = id.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream command = new ByteArrayOutputStream();
        command.write(Protocol.CMD_SET_ID);
        command.write(secret.length);
        command.write(secret, 0, secret.length);
        command.write(value, 0, value.length);
        return command.toByteArray();
    }

    /** An empty name restores the default. */
    static byte[] setName(String name) {
        byte[] value = name.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream command = new ByteArrayOutputStream();
        command.write(Protocol.CMD_SET_NAME);
        command.write(value, 0, value.length);
        return command.toByteArray();
    }

    /** restarts: the command restarts the controller, so losing the link after it is fine. */
    static ConfigClient send(Context context, BluetoothDevice device, byte[] command, boolean restarts, Callback callback) {
        ConfigClient client = new ConfigClient(command, restarts, callback);
        client.main.postDelayed(() -> client.finish("the controller did not answer"), TIMEOUT_MS);
        client.gatt = device.connectGatt(context.getApplicationContext(), false, client.gattCallback, BluetoothDevice.TRANSPORT_LE);
        return client;
    }

    /** Stops without calling back. */
    void cancel() {
        finished = true;
        close();
    }

    private void close() {
        main.removeCallbacksAndMessages(null);
        if (gatt != null) {
            gatt.disconnect();
            gatt.close();
        }
    }

    private void finish(String error) {
        finish(error, null);
    }

    private void finish(String error, ControllerState state) {
        main.post(() -> {
            if (finished)
                return;
            finished = true;
            close();
            callback.onResult(error, state);
        });
    }

    /** The phone may still be busy with another request, so try for a few seconds. */
    private void subscribe(int triesLeft) {
        if (finished)
            return;
        if (GattCompat.enableNotifications(gatt, control))
            return;
        if (triesLeft == 0)
            finish("the phone's Bluetooth is busy; try again");
        else
            main.postDelayed(() -> subscribe(triesLeft - 1), 300);
    }

    private void onNotification(byte[] value) {
        if (value == null || value.length < 2)
            return;
        int event = value[0] & 0xFF;
        int status = value[1] & 0xFF;
        String error = status == 0 ? null : Protocol.statusText(status);
        if (event == Protocol.EVT_STATE)
            finish(error, ControllerState.parse(value));
        else if (event == Protocol.EVT_ID_SET || event == Protocol.EVT_NAME_SET || event == Protocol.EVT_ACTION
            || event == Protocol.EVT_DATA_ERROR)
            finish(error);
    }

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED)
                g.requestMtu(Protocol.MTU);
            else if (newState == BluetoothProfile.STATE_DISCONNECTED)
                finish(restarts && commandWritten ? null : "disconnected");
        }

        @Override
        public void onMtuChanged(BluetoothGatt g, int mtu, int status) {
            if (discovering)
                return;
            discovering = true;
            if (!g.discoverServices())
                finish("could not read the controller's services");
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            if (control != null)
                return;
            BluetoothGattService service = g.getService(Protocol.OTA_SERVICE);
            control = service == null ? null : service.getCharacteristic(Protocol.OTA_CONTROL);
            if (control == null || control.getDescriptor(Protocol.CCCD) == null)
                finish("the phone has an old service list; forget the controller and pair it again");
            else
                main.post(() -> subscribe(10));
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor descriptor, int status) {
            if (commandSent)
                return;
            commandSent = true;
            if (status != BluetoothGatt.GATT_SUCCESS || !GattCompat.write(g, control, command))
                finish("could not write (is the controller paired?)");
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic characteristic, int status) {
            if (status == BluetoothGatt.GATT_SUCCESS)
                commandWritten = true;
            else
                finish("write rejected (status " + status + ")");
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic characteristic, byte[] value) {
            onNotification(value);
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic characteristic) {
            onNotification(characteristic.getValue());
        }
    };
}
