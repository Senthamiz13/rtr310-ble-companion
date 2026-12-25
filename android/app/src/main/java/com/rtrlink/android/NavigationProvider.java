package com.rtrlink.android;

/** Navigation Provider abstraction for Apache RTR 310. */
public interface NavigationProvider {

    /** Called when a new navigation maneuver is available. */
    void onManeuverUpdate(int maneuverType, int pictogramCode, int distanceMeters, int remainingTimeSeconds);

    /** Called when navigation is active/inactive. */
    void onNavigationStatusChanged(boolean active);

    /** Called when destination is set. */
    void onDestinationSet(String destination);

    /** Called when navigation is cleared/ended. */
    void onNavigationCleared();
}