# Cluster arrow mapping (Apache RTR 310)

Which number makes the bike draw which arrow, and which turns RTR Link sends it for.
The number goes in byte 9 of the navigation frame `5A 4E`. All arrow numbers here are decimal unless they start with `0x`.

**The cluster uses Mappls (MapmyIndia) maneuver IDs as they are.** TVS Connect's Google table (`0x57` straight, `0x10` right, ...) is for a different type of display and gives wrong or blank arrows on this bike.

## How each number is known

"Seen" means read off two videos of the RTR 310's display, both 27 Dec 2026: 53 numbers in the first, roundabouts 65 to 71 in the second. All 24 arrows the apps use have been seen.

## Arrows RTR Link sends

The same 24 in both apps: `ClusterManeuver` in `ios/TVSBikeApp/ClusterNavigation.swift` and `BikeProtocol.Maneuver` in Android.

| Turn | Number | Hex | Known from |
|---|---|---|---|
| Left | 0 | 0x00 | Seen |
| Sharp left | 1 | 0x01 | Seen |
| Slight left | 2 | 0x02 | Seen |
| Right | 3 | 0x03 | Seen |
| Sharp right | 4 | 0x04 | Seen |
| Slight right | 5 | 0x05 | Seen |
| U-turn left | 6 | 0x06 | Seen |
| Straight | 7 | 0x07 | Seen |
| Destination | 8 | 0x08 | Seen |
| Exit right | 9 | 0x09 | Seen |
| Merge left | 10 | 0x0A | Seen |
| Keep left | 15 | 0x0F | Seen |
| Keep right | 16 | 0x10 | Seen |
| Leave the roundabout | 23 | 0x17 | Seen |
| Exit left | 34 | 0x22 | Seen |
| Merge right | 35 | 0x23 | Seen |
| U-turn right | 41 | 0x29 | Seen |
| Roundabout, sharp left | 65 | 0x41 | Seen |
| Roundabout, left | 66 | 0x42 | Seen |
| Roundabout, slight left | 67 | 0x43 | Seen |
| Roundabout, straight | 68 | 0x44 | Seen |
| Roundabout, slight right | 69 | 0x45 | Seen |
| Roundabout, right | 70 | 0x46 | Seen |
| Roundabout, sharp right | 71 | 0x47 | Seen |

Which turn to use 10, 23 and 35 for is our reading of the drawing and of TVS Connect's names.

While Google is rerouting, or when Android cannot tell the turn, the apps send 33, which is blank, so an old arrow is not left on the display.

### Roundabout rule

From Mappls' code in TVS Connect 8.12.3, for countries that drive on the left. The second video shows the same seven directions. The angle is the exit angle Mappls gives for the roundabout.

| Exit angle | Number |
|---|---|
| up to 45° | 65 |
| up to 90° | 66 |
| up to 135° | 67 |
| up to 180° (also when the angle is missing) | 68 |
| up to 225° | 69 |
| up to 270° | 70 |
| over 270° | 71 |

For countries that drive on the right, the same code uses 58 to 64. Of those only 64 was tried, and it is blank on this bike.

## Everything the video tests showed

59 different numbers were sent. Numbers not listed here have not been tried.

| Number | What the bike drew |
|---|---|
| 0 | Left turn |
| 1 | Sharp left, arrow pointing back down |
| 2 | Slight left |
| 3 | Right turn |
| 4 | Sharp right, arrow pointing back down |
| 5 | Slight right |
| 6 | U-turn to the left |
| 7 | Straight up |
| 8 | Circle with a dot |
| 9 | Two-line road, arrow leaving to the upper right |
| 10 | Two-line road on the left, arrow on its right pointing up-left towards it |
| 11 | Straight road with a side turn to the left |
| 12 | Straight road with a side turn to the right |
| 13 | End of the road, left |
| 14 | End of the road, right |
| 15 | Fork, left branch |
| 16 | Fork, right branch |
| 17 | Straight road with a sharp turn back to the left |
| 18 | Straight road with a sharp turn back to the right |
| 19 | Straight road with a slight left |
| 20 | Straight road with a slight right |
| 21 | Straight across a side road |
| 22 | Curved arrow, over to the left and down |
| 23 | Bent arrow, right then up-left |
| 24 | Curved arrow, over to the right and down |
| 25 | Bent arrow, left then up-right |
| 34 | Two-line road, arrow leaving to the upper left |
| 35 | Two-line road on the right, arrow on its left pointing up-right towards it |
| 41 | U-turn to the right |
| 50 | Compass, north |
| 51 | Compass, north-east |
| 52 | Compass, east |
| 53 | Compass, south-east |
| 54 | Compass, south |
| 56 | Compass, west |
| 57 | Compass, north-west |
| 65 | Roundabout, leaving to the lower left |
| 66 | Roundabout, leaving to the left |
| 67 | Roundabout, leaving to the upper left |
| 68 | Roundabout, straight on |
| 69 | Roundabout, leaving to the upper right |
| 70 | Roundabout, leaving to the right |
| 71 | Roundabout, leaving to the lower right |
| 72 | Angular arrow, up and over to the lower right. Meaning unknown, not used |
| 33, 39, 40, 49, 64, 85, 86, 87, 89, 96, 97, 98, 99, 100, 103 | Blank |

## iOS: Google Navigation SDK turn to arrow

"CW" is clockwise and "CCW" is counterclockwise.

| Google turn | Number |
|---|---|
| Straight, depart, name change, ferry, unspecified ramp or merge | 7 |
| Turn left / right | 0 / 3 |
| Turn slight left / right | 2 / 5 |
| Turn sharp left / right | 1 / 4 |
| U-turn CW / CCW (also on ramps) | 41 / 6 |
| Keep left / right, fork left / right (also on ramps) | 15 / 16 |
| Merge left / right | 10 / 35 |
| On-ramp left / right | 0 / 3 |
| Off-ramp left / right | 34 / 9 |
| Ramp slight left / right | 2 / 5 |
| Ramp sharp left / right | 1 / 4 |
| Roundabout sharp left, left, slight left | 65, 66, 67 |
| Roundabout straight, or no direction given | 68 |
| Roundabout slight right, right | 69, 70 |
| Roundabout sharp right or U-turn | 71 |
| Roundabout exit | 23 |
| Destination | 8 |

## Android: Google Maps notification to arrow

Google Maps' notification usually holds only the distance and the road as text. The turn is in the large icon, so Android reads that picture first (`ManeuverIcon.java`), then the text, and sends 33 (blank) if neither names a turn.

### Picture to arrow

| Picture | Number |
|---|---|
| Straight, start, straight past a side road, merge | 7 |
| Left / right | 0 / 3 |
| Slight left / right | 2 / 5 |
| Keep left / right | 15 / 16 |
| Sharp left / right | 1 / 4 |
| U-turn left / right | 6 / 41 |
| Roundabout leaving to the upper left | 67 |
| Roundabout straight on | 68 |
| Roundabout leaving to the right | 70 |
| Roundabout leaving to the lower right | 71 |
| Destination | 8 |

The known pictures come from https://github.com/rikurunico/arahin (MIT licence), captured in Indonesia, which also drives on the left. Other pictures, such as the remaining roundabout exits, show blank on the bike and are listed in Navigation diagnostics so they can be added.

### Text to arrow

Used only when the picture is missing or not recognised. English only. The first matching row wins.

| Text contains | Number |
|---|---|
| destination | 8 |
| roundabout or rotary, with a direction ("turn right") | 65 to 71 |
| "exit the roundabout" or "leave the roundabout" | 23 |
| roundabout or rotary, no direction ("take the 2nd exit") | 68 |
| U-turn, with "left" / otherwise | 6 / 41 |
| slight left / right | 2 / 5 |
| sharp left / right | 1 / 4 |
| turn left / right | 0 / 3 |
| keep, fork or stay, with left / right | 15 / 16 |
| exit or ramp, with left / right / neither | 34 / 9 / 7 |
| merge, with left / right / neither | 10 / 35 / 7 |
| straight, continue, head | 7 |
| left / right followed by onto, toward or on | 0 / 3 |

"Take the 2nd exit" does not say which way the exit points. If the picture is not recognised either, Android shows the straight-on roundabout arrow, so follow the phone there.

## The frame

20 bytes. Bytes 2 to 18 are XORed with `0xEA` before sending. Repeated every 0.4 seconds.

| Byte | Content |
|---|---|
| 0, 1 | `5A 4E` |
| 2-3 | Metres to the turn, high byte first |
| 4-5 | Minutes left |
| 6-8 | Metres left |
| 9 | **Arrow number** |
| 10 | 2 |
| 11 | Status: `0xFF`, or `0x00` on arrival |
| 12 | Unit: 0 = km |
| 13 | Alert: 0, or 1 for no GPS or no network |
| 14 | Prefix: 5 = 1 km or more, 1 = 65 to 999 m, 3 = left now, 4 = right now, 6 = no GPS, 0 = none |
| 15-17 | 0 |
| 18 | **Checksum**: `0xFF` minus the low byte of the sum of bytes 0 to 17, before the XOR |
| 19 | `FF` |

Turns did not show while the checksum was missing and bytes 10, 11 and 14 were wrong. All 105 navigation frames in the TVS Connect captures have a valid checksum.

Checked against frames captured from TVS Connect, shown before the XOR:

```
left, 41 m      5a 4e 00 29 00 b6 01 f0 18 00 02 ff 00 00 03 00 00 00 6b ff
clear display   5a 4e 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 57 ff
```

## Older notes this replaces

- `docs/bike_ble_protocol.md`, sections 13.4.2 to 13.4.5.
- The arrow tables in `docs/rtr310_app_protocol_design.md`.
