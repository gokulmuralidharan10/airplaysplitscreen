package com.splitcast.tv;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Announces the receiver on the local network so iPhones and Macs list it. */
final class Advertiser {
    private static final String TAG = "SplitCast";

    private final NsdManager nsd;
    private final WifiManager.MulticastLock multicastLock;
    private final List<NsdManager.RegistrationListener> active = new ArrayList<>();

    Advertiser(Context context) {
        nsd = context.getSystemService(NsdManager.class);
        WifiManager wifi = context.getApplicationContext().getSystemService(WifiManager.class);
        multicastLock = wifi == null ? null : wifi.createMulticastLock("splitcast");
        if (multicastLock != null) multicastLock.setReferenceCounted(false);
    }

    synchronized void advertise(String name, String type, int port, byte[] txt) {
        if (multicastLock != null) multicastLock.acquire();
        NsdServiceInfo info = new NsdServiceInfo();
        info.setServiceName(name);
        info.setServiceType(type);
        info.setPort(port);
        for (Map.Entry<String, String> e : TxtRecord.parse(txt).entrySet()) {
            info.setAttribute(e.getKey(), e.getValue());
        }
        NsdManager.RegistrationListener listener = new LoggingListener();
        nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener);
        active.add(listener);
    }

    synchronized void withdrawAll() {
        for (NsdManager.RegistrationListener listener : active) {
            try {
                nsd.unregisterService(listener);
            } catch (IllegalArgumentException e) {
                Log.w(TAG, "service was not registered", e);
            }
        }
        active.clear();
        if (multicastLock != null && multicastLock.isHeld()) multicastLock.release();
    }

    private static final class LoggingListener implements NsdManager.RegistrationListener {
        @Override public void onServiceRegistered(NsdServiceInfo info) {
            Log.i(TAG, "advertising " + info.getServiceName());
        }

        @Override public void onRegistrationFailed(NsdServiceInfo info, int error) {
            Log.e(TAG, "could not advertise " + info.getServiceName() + ": error " + error);
        }

        @Override public void onServiceUnregistered(NsdServiceInfo info) {}

        @Override public void onUnregistrationFailed(NsdServiceInfo info, int error) {
            Log.w(TAG, "could not withdraw " + info.getServiceName() + ": error " + error);
        }
    }
}
