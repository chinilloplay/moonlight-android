package com.limelight.nubeplay;

import android.content.Context;
import android.preference.PreferenceManager;

import com.limelight.binding.input.virtual_controller.VirtualController;
import com.limelight.nvstream.input.ControllerPacket;

import java.util.ArrayList;
import java.util.List;

/**
 * Button links ("combos") for the on-screen controller: "when I use X, also press Y".
 * Example: Right stick -> RB, so moving the right stick also holds RB.
 * Saved on the phone, used every session.
 */
public class NubeLinks {
    private static final String PREF = "nubeplay_button_links";
    public static final int MAX_LINKS = 8;

    // what can start a link (the last two only start links, they can't be "pressed")
    public static final String[] NAMES = {
            "A", "B", "X", "Y", "LB", "RB", "LT", "RT", "Start", "Back / Select",
            "L3 (left stick click)", "R3 (right stick click)",
            "D-pad up", "D-pad down", "D-pad left", "D-pad right",
            "Left stick (moving it)", "Right stick (moving it)"};
    public static final int LT = 6, RT = 7, LEFT_STICK = 16, RIGHT_STICK = 17;
    public static final int TARGET_COUNT = 16;   // A ... D-pad right

    private static final int[] FLAGS = {
            ControllerPacket.A_FLAG, ControllerPacket.B_FLAG, ControllerPacket.X_FLAG, ControllerPacket.Y_FLAG,
            ControllerPacket.LB_FLAG, ControllerPacket.RB_FLAG, 0, 0,
            ControllerPacket.PLAY_FLAG, ControllerPacket.BACK_FLAG,
            ControllerPacket.LS_CLK_FLAG, ControllerPacket.RS_CLK_FLAG,
            ControllerPacket.UP_FLAG, ControllerPacket.DOWN_FLAG, ControllerPacket.LEFT_FLAG, ControllerPacket.RIGHT_FLAG};

    private static final int STICK_MOVED = 0x2000;   // about a quarter of the way out
    private static final int TRIGGER_DOWN = 0x20;

    /** Each link is {from, to}. */
    public static List<int[]> load(Context c) {
        List<int[]> out = new ArrayList<>();
        String s = PreferenceManager.getDefaultSharedPreferences(c).getString(PREF, "");
        for (String part : s.split(",")) {
            String[] ft = part.split(":");
            if (ft.length != 2) {
                continue;
            }
            try {
                int f = Integer.parseInt(ft[0]), t = Integer.parseInt(ft[1]);
                if (f >= 0 && f < NAMES.length && t >= 0 && t < TARGET_COUNT && f != t) {
                    out.add(new int[]{f, t});
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    public static void save(Context c, List<int[]> links) {
        StringBuilder sb = new StringBuilder();
        for (int[] l : links) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(l[0]).append(':').append(l[1]);
        }
        PreferenceManager.getDefaultSharedPreferences(c).edit().putString(PREF, sb.toString()).apply();
    }

    public static String describe(int[] l) {
        return "When I use " + NAMES[l[0]] + "  →  also press " + NAMES[l[1]];
    }

    private static boolean active(int what, VirtualController.ControllerInputContext in) {
        switch (what) {
            case LT:
                return (in.leftTrigger & 0xFF) >= TRIGGER_DOWN;
            case RT:
                return (in.rightTrigger & 0xFF) >= TRIGGER_DOWN;
            case LEFT_STICK:
                return Math.abs((int) in.leftStickX) > STICK_MOVED || Math.abs((int) in.leftStickY) > STICK_MOVED;
            case RIGHT_STICK:
                return Math.abs((int) in.rightStickX) > STICK_MOVED || Math.abs((int) in.rightStickY) > STICK_MOVED;
            default:
                return ((in.inputMap & 0xFFFF) & FLAGS[what]) != 0;
        }
    }

    /** The controller state with every linked button added (the original is left untouched). */
    public static VirtualController.ControllerInputContext apply(List<int[]> links,
                                                                 VirtualController.ControllerInputContext in) {
        if (links == null || links.isEmpty()) {
            return in;
        }
        VirtualController.ControllerInputContext out = new VirtualController.ControllerInputContext();
        out.leftStickX = in.leftStickX;
        out.leftStickY = in.leftStickY;
        out.rightStickX = in.rightStickX;
        out.rightStickY = in.rightStickY;
        out.leftTrigger = in.leftTrigger;
        out.rightTrigger = in.rightTrigger;
        int map = in.inputMap & 0xFFFF;
        for (int[] l : links) {
            if (!active(l[0], in)) {
                continue;
            }
            if (l[1] == LT) {
                out.leftTrigger = (byte) 0xFF;
            } else if (l[1] == RT) {
                out.rightTrigger = (byte) 0xFF;
            } else {
                map |= FLAGS[l[1]];
            }
        }
        out.inputMap = (short) map;
        return out;
    }
}
