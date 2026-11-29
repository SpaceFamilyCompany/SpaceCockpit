package dev.navi.dash;

import android.location.Location;

/** Android の位置情報を、HUD のデータに渡す。 */
class GpsReader {
    static void read(DriveData drive, Location l) {
        drive.gps(l.hasSpeed() ? l.getSpeed() : Float.NaN,
                l.hasBearing() ? l.getBearing() : Float.NaN,
                l.hasAltitude() ? (float) l.getAltitude() : Float.NaN,
                l.hasAccuracy() ? l.getAccuracy() : Float.NaN,
                l.getElapsedRealtimeNanos() / 1000000L);
    }
}
