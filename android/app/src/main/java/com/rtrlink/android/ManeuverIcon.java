package com.rtrlink.android;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads the turn from the arrow picture in Google Maps' navigation notification. The text usually holds only
 * the distance and the road, so the picture is the only place the turn is given.
 *
 * The picture is shrunk to a 16x16 grid of opacity (0-15) and compared with pictures captured from real
 * Google Maps notifications in a country that drives on the left. No Android classes, so it can be tested.
 *
 * The method and the captured pictures come from https://github.com/rikurunico/arahin (ManeuverIcon.kt):
 *
 * MIT License
 *
 * Copyright (c) 2026 Wazir Qorni Abud
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
final class ManeuverIcon {
    private static final int GRID = 16;
    /** The same picture at another size stays within about 70. Two different turns are 349 or more apart. */
    private static final int MAX_DIFFERENCE = 160;

    private static final class Known {
        final BikeProtocol.Maneuver maneuver;
        final int[] grid;
        Known(BikeProtocol.Maneuver maneuver, int[] grid) { this.maneuver = maneuver; this.grid = grid; }
    }

    private static final List<Known> KNOWN = new ArrayList<>();

    private ManeuverIcon() { }

    /** alpha holds one 0-255 value per pixel. Null when the picture is too small to use. */
    static int[] grid(int[] alpha, int w, int h) {
        if (w < GRID || h < GRID) return null;
        int[] out = new int[GRID * GRID];
        for (int i = 0; i < out.length; i++) {
            int cx = i % GRID, cy = i / GRID, sum = 0, n = 0;
            for (int y = cy * h / GRID; y < (cy + 1) * h / GRID; y++) {
                for (int x = cx * w / GRID; x < (cx + 1) * w / GRID; x++) { sum += alpha[y * w + x]; n++; }
            }
            out[i] = sum / n / 16;
        }
        return out;
    }

    /** Null when the picture is not one we know. */
    static BikeProtocol.Maneuver match(int[] grid) {
        Known best = null;
        int bestDifference = Integer.MAX_VALUE;
        for (Known k : KNOWN) {
            int d = 0;
            for (int i = 0; i < grid.length; i++) d += Math.abs(k.grid[i] - grid[i]);
            if (d < bestDifference) { bestDifference = d; best = k; }
        }
        return bestDifference <= MAX_DIFFERENCE ? best.maneuver : null;
    }

    /** One hex digit per cell, so an unknown picture can be reported and added here. */
    static String describe(int[] grid) {
        StringBuilder s = new StringBuilder(grid.length);
        for (int v : grid) s.append(Character.forDigit(v, 16));
        return s.toString();
    }

    /** mirrored is what the same picture means when flipped left to right, or null when a flip is not used. */
    private static void add(BikeProtocol.Maneuver maneuver, BikeProtocol.Maneuver mirrored, String hex) {
        int[] grid = new int[GRID * GRID], flipped = new int[GRID * GRID];
        for (int i = 0; i < grid.length; i++) grid[i] = Character.digit(hex.charAt(i), 16);
        for (int i = 0; i < grid.length; i++) flipped[i] = grid[i / GRID * GRID + GRID - 1 - i % GRID];
        KNOWN.add(new Known(maneuver, grid));
        if (mirrored != null) KNOWN.add(new Known(mirrored, flipped));
    }

    static {
        // straight
        add(BikeProtocol.Maneuver.STRAIGHT, null,
                "0000000000000000000000000000000000000006700000000000006ff8000000000006ffff80000000006fdefbf800000000dd1de0ce00000000100de0010000"
                        + "0000000de00000000000000de00000000000000de00000000000000de00000000000000de00000000000000de000000000000000000000000000000000000000");
        // depart
        add(BikeProtocol.Maneuver.STRAIGHT, null,
                "0000000000000000000000000000000000000006700000000000006ff8000000000006ffff80000000006fdefbf800000000dd1de0ce00000000100de0010000"
                        + "0000000de00000000000000de000000000000004500000000000000de000000000000004500000000000000de000000000000000000000000000000000000000");
        // straight-past-branch
        add(BikeProtocol.Maneuver.STRAIGHT, BikeProtocol.Maneuver.STRAIGHT,
                "000000000000000000000003100000000000004fd2000000000004fffe20000000004fefefe200000000fe2fb5fd00000000520fb04400000000002fa0000000"
                        + "000000afa7640000000008fd7677710000006fc1000260000001fd00000000000006f500000000000008f1000000000000000000000000000000000000000000");
        // merge
        add(BikeProtocol.Maneuver.STRAIGHT, null,
                "0000000000000000000000000000000000000006700000000000006ff8000000000006ffff80000000006fdefbf800000000dd1df0ce00000000100ff1010000"
                        + "0000007ff8000000000003fddf50000000001ee21ef2000000008f5003fa00000000ed0000bf00000001f900007f200000000000000000000000000000000000");
        // left
        add(BikeProtocol.Maneuver.LEFT, BikeProtocol.Maneuver.RIGHT,
                "0000000000000000000000000000000000000710000000000000af7000000000000af9000000000000afe7777777400004fffffffffffa00006fe4222223af60"
                        + "0007fc0000000fa000008f7000000fa00000050000000fa00000000000000fa00000000000000fa00000000000000fa000000000000000000000000000000000");
        // right
        add(BikeProtocol.Maneuver.RIGHT, BikeProtocol.Maneuver.LEFT,
                "0000000000000000000000000000000000000000007000000000000005fc000000000000007fc00000037777777dfc00009fffffffffff6004fb3222223df800"
                        + "08f2000000bf900008f1000005fa000008f100000050000008f100000000000008f100000000000008f100000000000000000000000000000000000000000000");
        // slight-left
        add(BikeProtocol.Maneuver.SLIGHT_LEFT, BikeProtocol.Maneuver.SLIGHT_RIGHT,
                "000000000000000000000000000000000000deeeee0000000000effcbb0000000000eff9000000000000ebafa00000000000eb0afb0000000000da00afb00000"
                        + "000000000af700000000000000de000000000000005f600000000000000f900000000000000eb00000000000000eb00000000000000000000000000000000000");
        // keep-left
        add(BikeProtocol.Maneuver.KEEP_LEFT, BikeProtocol.Maneuver.KEEP_RIGHT,
                "00000000000000000000000000000000003eeeee90000000003ffebb70000000003fff5000027100003f8ef500277100003f62ef41771000003f502fe7710000"
                        + "00000007fb40000000000001fd10000000000000de00000000000000df00000000000000df00000000000000df00000000000000000000000000000000000000");
        // keep-right
        add(BikeProtocol.Maneuver.KEEP_RIGHT, BikeProtocol.Maneuver.KEEP_LEFT,
                "0000000000000000000000000000000000000008eeeee50000000006bbeff5000016200003fff500000672004fe7f50000006724fe34f5000000077df303f400"
                        + "000003af80000000000000cf10000000000000de00000000000000dd00000000000000dd00000000000000dd0000000000000000000000000000000000000000");
        // sharp-right
        add(BikeProtocol.Maneuver.SHARP_RIGHT, BikeProtocol.Maneuver.SHARP_LEFT,
                "000000000000000000000000000000000000000000000000001bff8000000000009facfa0000000000ec00afb000000000eb000afb008e0000eb0000afb09f00"
                        + "00eb00000afb9f0000eb000000afff0000eb0000789fff0000eb0000ffffff0000eb00000111110000eb00000000000000000000000000000000000000000000");
        // u-turn
        add(BikeProtocol.Maneuver.U_TURN_RIGHT, BikeProtocol.Maneuver.U_TURN_LEFT,
                "0000000000000000000000000000000000005cec810000000009ffcefd100000005fa0006fb0000000bf00000af1000000ec000006f3000000eb001606f30600"
                        + "00eb009f86f4bf5000eb001dfdfdfa0000eb0001cfffa00000eb00000cfa000000eb00000070000000eb00000000000000000000000000000000000000000000");
        // roundabout-exit-1
        add(BikeProtocol.Maneuver.ROUNDABOUT_SLIGHT_LEFT, null,
                "000000000000000000000000000000000008eeeee50000000009ffcbb40000000009ffb0000000000009faf9344100000009f0bfc77720000008f0af70167000"
                        + "000000ec00027200000000fb00027200000000af500670000000002effb73000000000018fb20000000000001f90000000000000000000000000000000000000");
        // roundabout-exit-2
        add(BikeProtocol.Maneuver.ROUNDABOUT_STRAIGHT, null,
                "00000005600000000000004ff6000000000004ffff60000000004feefdf600000000de2de1df00000000214ef2120000000009ffe750000000004fb204730000"
                        + "00008f200075000000009f100075000000005fa00473000000000affd76000000000006ef30000000000000de000000000000000000000000000000000000000");
        // roundabout-exit-3
        add(BikeProtocol.Maneuver.ROUNDABOUT_RIGHT, null,
                "00000000000000000000000000000000000000000000000000179600008a000003ffffd1008fb0000df517fa0009fb003f8000bfccccffb03f80009eddddffb0"
                        + "0ee202750007fc0005ffe971006fd100003cf61000ad10000006f300000000000006f300000000000006f3000000000000000000000000000000000000000000");
        // roundabout-exit-3-sharp
        add(BikeProtocol.Maneuver.ROUNDABOUT_SHARP_RIGHT, null,
                "0000000000000000000000000000000000001320000000000007fffc10000000005fd79fd000000000ce0009f500000000ec0005f600000000bf200bf4000000"
                        + "004ff78ff203f4000006fc79fe24f5000001f8006fe6f5000001f80005fff5000001f80599dff5000001f809fffff50000000000000000000000000000000000");
        // destination
        add(BikeProtocol.Maneuver.ARRIVED, null,
                "0000000000000000000000588600000000003efccfe500000002fa10008f4000000bb000000ad000001f40078002f200003f104ff600f500003f101de200f500"
                        + "000f50000004f200000ad000000bc0000001f800007f300000005f6005f60000000006f76f8000000000006ff700000000000004500000000000000000000000");
        // destination-road
        add(BikeProtocol.Maneuver.ARRIVED, BikeProtocol.Maneuver.ARRIVED,
                "0000320000000000008fffc20000000007f613ce100000000f60200e800000003f22f90ab00000002f30a40ca00000000d90002f4000000006f200ad0a06a400"
                        + "00da03f57f5bfb00004f6db2ffffff000008fe1cff2aff400000933fffadff900000008fffbeffe0000000cfff19fff200000000000000000000000000000000");
    }
}
