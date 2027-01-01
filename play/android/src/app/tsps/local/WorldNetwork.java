package app.tsps.local;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;

import java.net.Inet4Address;

final class WorldNetwork {
    static final int WEB_PORT = 3000;
    static final String LOCAL_PLAY = "http://127.0.0.1:" + WEB_PORT + "/play/";
    static final int ADMIN_PORT = 49600;
    static final String ADMIN = "http://127.0.0.1:" + ADMIN_PORT;

    static String wifiAddress(Context context) {
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        for (Network network : manager.getAllNetworks()) {
            NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
            LinkProperties properties = manager.getLinkProperties(network);
            if (capabilities == null || properties == null ||
                !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue;
            for (LinkAddress link : properties.getLinkAddresses()) {
                if (link.getAddress() instanceof Inet4Address) return link.getAddress().getHostAddress();
            }
        }
        return null;
    }
}
