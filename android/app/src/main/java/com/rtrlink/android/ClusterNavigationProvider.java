package com.rtrlink.android;

/** Default implementation that sends navigation frames via the cluster BLE path using BikeProtocol.buildNavigationFrame(). */
class ClusterNavigationProvider implements NavigationProvider {

    private BikeBleService bike;
    private int currentManeuverType;
    private int currentPictogram;
    private int currentDistanceM;
    private int currentRemainingTimeSec;
    private boolean navigationActive;

    public ClusterNavigationProvider(BikeBleService bike) {
        this.bike = bike;
    }

    @Override
    public void onManeuverUpdate(int maneuverType, int pictogramCode, int distanceMeters, int remainingTimeSeconds) {
        this.currentManeuverType = maneuverType;
        this.currentPictogram = pictogramCode;
        this.currentDistanceM = distanceMeters;
        this.currentRemainingTimeSec = remainingTimeSeconds;
        // Send navigation frame via the cluster
        if (bike != null) {
            byte[] frame = BikeProtocol.buildNavigationFrame(
                navigationActive, pictogramCode, distanceMeters, 0, currentRemainingTimeSec / 60);
            // In a real integration, write to BLE connection
            // bike.writeBle(frame);
        }
    }

    @Override
    public void onNavigationStatusChanged(boolean active) {
        this.navigationActive = active;
        if (bike != null) {
            byte[] frame = BikeProtocol.buildNavigationFrame(
                active, currentPictogram, currentDistanceM, 0, currentRemainingTimeSec / 60);
            // bike.writeBle(frame);
        }
    }

    @Override
    public void onDestinationSet(String destination) {
        // No frame needed for destination set; could send initial pictogram 0x21
    }

    @Override
    public void onNavigationCleared() {
        onNavigationStatusChanged(false);
    }
}