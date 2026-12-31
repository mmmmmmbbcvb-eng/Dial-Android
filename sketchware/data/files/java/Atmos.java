package com.my.dial;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;

/** The Dolby Atmos note shown in Settings, worded by what this phone can decode. */
public final class Atmos {
    private Atmos() { }

    public static String note() {
        return deviceHasAtmos()
                ? "Atmos versions aren't available from this source, so these songs play in their usual version"
                : "This device can't play Atmos, so these songs play in their usual version";
    }

    /** True when the phone has a decoder for an Atmos stream (E-AC-3 JOC or AC-4). */
    private static boolean deviceHasAtmos() {
        try {
            for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.ALL_CODECS).getCodecInfos()) {
                if (info.isEncoder()) continue;
                for (String type : info.getSupportedTypes()) {
                    if ("audio/eac3-joc".equalsIgnoreCase(type) || "audio/ac4".equalsIgnoreCase(type)) return true;
                }
            }
        } catch (Throwable ignored) { }
        return false;
    }
}
