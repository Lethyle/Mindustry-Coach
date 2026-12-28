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
            return "This tile is occupied or beside a drill";
        case "unsafe-junction":
            return "Junction needs a clear, straight crossing";
        case "short-branch":
            return "Drag farther to create a branch";
        case "splitter-loop":
            return "Branch would feed back into itself";
        case "protected-anchor":
            return "This connection must stay in place";
        case "blocked-discharge":
            return "Output tile is blocked";
        case "active-pickup":
            return "Keep this belt connected to its drills";
        case "blocked-slide":
            return restricted ? "Corners blocked. Release Shift to simplify"
                    : "Segment blocked. Hold Alt to route through cursor";
        default:
            return branch ? "No clear branch from this belt" : "No clear route through that tile";
        }
    }

}
