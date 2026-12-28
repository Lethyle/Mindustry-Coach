/*
 * Translate gesture rejection codes into actionable player feedback.
 *
 * Referenced by ConveyorEdit.
 * Uses BranchDevices.
 */
package mod.mining;

final class EditFeedback {
    static String explanation(String result, boolean restricted, boolean branch) {
        switch (result) {
            case "no-available-device":
                String hint = BranchDevices.branchHint();
                return hint == null ? "No splitter fits this connection" : hint;
            case "occupied-waypoint":
                return "This tile is unavailable";
            case "unsafe-junction":
                return "Junction needs a clear, straight crossing";
            case "short-branch":
                return "Drag farther to create a branch";
            case "splitter-loop":
                return "Branch would feed back into itself";
            case "protected-anchor":
                return "No clear way to reconnect the incoming belts here";
            case "blocked-discharge":
                return "Output tile is blocked";
            case "blocked-slide":
                return restricted ? "Corners blocked. Release Shift to simplify"
                        : "Segment blocked. Hold Alt to route through cursor";
            default:
                return branch ? "No clear branch from this belt" : "No clear route through that tile";
        }
    }

}
