package com.gathin.tvhome;

import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;

import java.util.List;

/**
 * headphones_manual: Bluetooth headphones (A2DP) that play the TV's sound. Needs BLUETOOTH_CONNECT, granted with
 * `pm grant`; without it everything here reports nothing. Android lets only system apps connect or disconnect a
 * device, so HomeKeyService does that by working the TV settings' accessory screen (HomeKeyService.switchHeadphones).
 */
final class Headphones {
    /** Called on the main thread with the device that connected (connected) or the one that went (!connected);
     *  initial: the state found when the proxy came up (device null if none is connected), not a change. */
    interface Listener {
        void onChange(BluetoothDevice device, boolean connected, boolean initial);
    }

    private final Context context;
    private final Listener listener;
    private BluetoothA2dp a2dp;
    private BroadcastReceiver receiver;

    Headphones(Context context, Listener listener) {
        this.context = context;
        this.listener = listener;
        BluetoothAdapter adapter = adapter(context);
        if (adapter == null) return;
        try {
            adapter.getProfileProxy(context, new BluetoothProfile.ServiceListener() {
                @Override
                public void onServiceConnected(int profile, BluetoothProfile proxy) {
                    a2dp = (BluetoothA2dp) proxy;
                    listener.onChange(connected(), true, true);
                }

                @Override
                public void onServiceDisconnected(int profile) {
                    a2dp = null;
                }
            }, BluetoothProfile.A2DP);
        } catch (SecurityException noPermission) {
            return;
        }
        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                int state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1);
                if (state == BluetoothProfile.STATE_CONNECTED) listener.onChange(device, true, false);
                else if (state == BluetoothProfile.STATE_DISCONNECTED) listener.onChange(device, false, false);
            }
        };
        context.registerReceiver(receiver, new IntentFilter(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED));
    }

    void release() {
        if (receiver != null) context.unregisterReceiver(receiver);
        receiver = null;
        BluetoothAdapter adapter = adapter(context);
        if (a2dp != null && adapter != null) adapter.closeProfileProxy(BluetoothProfile.A2DP, a2dp);
        a2dp = null;
    }

    /** The headphones playing now, or null. */
    BluetoothDevice connected() {
        try {
            List<BluetoothDevice> devices = a2dp != null ? a2dp.getConnectedDevices() : null;
            return devices == null || devices.isEmpty() ? null : devices.get(0);
        } catch (SecurityException noPermission) {
            return null;
        }
    }

    /** Paired headphones that could be connected, the first one; null if none is paired. */
    static BluetoothDevice paired(Context context) {
        BluetoothAdapter adapter = adapter(context);
        if (adapter == null || !adapter.isEnabled()) return null;
        try {
            for (BluetoothDevice d : adapter.getBondedDevices()) {
                BluetoothClass c = d.getBluetoothClass();
                if (c != null && c.getMajorDeviceClass() == BluetoothClass.Device.Major.AUDIO_VIDEO) return d;
            }
        } catch (SecurityException noPermission) {
            // not granted
        }
        return null;
    }

    /** The name the TV settings list the device under (its alias, if renamed there). */
    static String name(BluetoothDevice device) {
        try {
            String alias = android.os.Build.VERSION.SDK_INT >= 30 ? device.getAlias() : null;
            return alias != null ? alias : device.getName();
        } catch (SecurityException noPermission) {
            return null;
        }
    }

    private static BluetoothAdapter adapter(Context context) {
        BluetoothManager bm = context.getSystemService(BluetoothManager.class);
        return bm != null ? bm.getAdapter() : null;
    }
}
