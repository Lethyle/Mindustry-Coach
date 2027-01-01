/*
 * Collect player-facing diagnostics and export planning cases.
 *
 * Referenced by PlacementRenderer.
 * Uses HeatmapGenerator, PlanningCase, PlannerNotice.
 */
package mod.ui;

import arc.Core;
import arc.scene.ui.layout.Table;
import arc.scene.event.Touchable;
import arc.util.Log;
import mindustry.Vars;
import mod.HeatmapGenerator;
import mod.debug.PlanningCase;
import mod.planning.*;
import mod.planning.layout.*;
import java.util.*;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

final class PlanDebug {
    private final PlacementRenderer renderer;
    // Game-thread only. Keep a bounded, world-local history with no typed content.
    private final Deque<String> interactions = new ArrayDeque<>();
    private long started = System.nanoTime();
    java.util.function.Supplier<String> mode = () -> "-";

    private static String kind(Object o) {
        return o == null ? "-" : o.getClass().getName();
    }

    void record(String event, int x, int y, String outcome) {
        if (!renderer.planRequested() || Vars.state.isMenu())
            return;
        var layout = HeatmapGenerator.layout;
        var pt = Core.input.mouseWorld(x, y);
        int tx = mindustry.core.World.toTile(pt.x), ty = mindustry.core.World.toTile(pt.y);
        var edit = renderer.gesture;
        var block = Vars.control.input.block;
        if (interactions.size() >= 256)
            interactions.removeFirst();
        interactions
                .addLast(
                        (System.nanoTime() - started) / 1000000 + "\t" + event + "\t" + outcome + "\t" + x + "," + y
                                + "\t" + tx + "," + ty + "\t" + Core.camera.position.x + "," + Core.camera.position.y
                                + "," + Core.camera.width + "\t" + mode.get() + "\t" + Core.input.ctrl() + "\t"
                                + Core.input.shift() + "\t" + Core.input.alt() + "\t"
                                + (block == null ? "-" : block.name) + "\t" + kind(Core.scene.hit(x, y, true)) + "\t"
                                + kind(Core.scene.getKeyboardFocus()) + "\t" + kind(Core.scene.getScrollFocus()) + "\t"
                                + Core.scene.hasDialog() + "\t" + HeatmapGenerator.awaitingPlan() + "\t"
                                + HeatmapGenerator.changeVersion() + "\t" + layout.key() + "\t"
                                + (layout.options.indexOf(layout) + 1) + "/" + layout.options.size() + "\t"
                                + (edit == null ? "-"
                                        : (edit.branch ? "branch"
                                                : edit.endpoint ? "endpoint"
                                                        : edit.output() ? "output" : edit.slide ? "slide" : "reroute")
                                                + " " + edit.pressed.x + "," + edit.pressed.y + " via " + edit.origin.x
                                                + "," + edit.origin.y + " " + edit.result() + " length="
                                                + edit.path().size() + " merge=" + edit.joining()
                                                + ("up".equals(event) ? " segment="
                                                        + edit.highlight().stream().map(e -> e.x + "," + e.y)
                                                                .collect(java.util.stream.Collectors.joining(";"))
                                                        : "")
                                                + (edit.target() == null
                                                        ? ""
                                                        : " target=" + edit.target().x + "," + edit.target().y
                                                                + " rotation=" + edit.target().rotation)
                                                + ("up".equals(event)
                                                        ? " route="
                                                                + java.util.Arrays.deepToString(edit.path().toArray())
                                                        : "")));
    }

    String history() {
        return "ms\tevent\toutcome\tscreen\ttile\tcameraXYWidth\tmode\tctrl\tshift\talt\tblock\thit\tkeyboard"
                + "\tscroll\tdialog\tpending\tworldRevision\tplan\toption\tedit\n" + String.join("\n", interactions)
                + "\n";
    }

    private PlanningCase data;
    private Path pending;
    private int candidate, stage, epoch;
    private boolean busy;
    BuildPlan preview;
    private Table bubble;

    PlanDebug(PlacementRenderer renderer) {
        this.renderer = renderer;
    }

    boolean active() {
        return data != null;
    }

    void reset() {
        interactions.clear();
        started = System.nanoTime();
        epoch++;
        busy = false;
        pending = null;
        baseline = null;
        close();
    }

    void close() {
        data = null;
        preview = null;
        network = null;
    }

    private void error(int token, Throwable t) {
        Core.app.post(() -> {
            if (token == epoch) {
                busy = false;
                Log.err(t);
                Vars.ui.showInfo("Coach diagnostics failed\n" + t);
            }
        });
    }

    private void open() {
        if (active()) {
            close();
            return;
        }
        var layout = HeatmapGenerator.layout;
        if (!renderer.planRequested() || layout.input == null || layout.plan == null) {
            if (layout.plan == null && layout.snapshot != null && !HeatmapGenerator.awaitingPlan()) {
                try {
                    save(false, new PlanningCase(layout));
                } catch (Exception ex) {
                    error(epoch, ex);
                }
            } else
                mod.ui.PlannerNotice.show("Select a deposit first", 3f);
            return;
        }
        int token = epoch;
        busy = true;
        CompletableFuture.runAsync(() -> {
            try {
                var result = new PlanningCase(layout);
                Core.app.post(() -> {
                    if (token != epoch)
                        return;
                    busy = false;
                    if (HeatmapGenerator.layout != layout) {
                        mod.ui.PlannerNotice.show("Plan changed. Open Debug again.", 3f);
                        return;
                    }
                    data = result;
                    if (!renderer.visible())
                        renderer.toggle();
                    select(result.trace.candidates.indexOf(result.trace.selected));
                });
            } catch (Exception e) {
                error(token, e);
            }
        });
    }

    private LayoutTrace.Candidate current() {
        return data.trace.candidates.get(candidate);
    }

    private LayoutTrace.Frame frame() {
        return current().stages.get(stage);
    }

    private void select(int i) {
        candidate = Math.floorMod(i, data.trace.candidates.size());
        step(current().stages.size() - 1);
    }

    private void step(int i) {
        stage = Math.floorMod(i, current().stages.size());
        if (current() == data.trace.selected) {
            preview = data.plan.plan;
            return;
        }
        List<PlanStep> steps = new ArrayList<>();
        var v = frame().view;
        for (int[] a : v.placements)
            steps.add(new PlanStep(data.plan.drill, a[0], a[1]));
        ItemRoutes.appendSteps(v.links, steps,
                data.plan.input.belt == null ? mindustry.content.Blocks.conveyor : data.plan.input.belt);
        preview = new BuildPlan(steps);
    }

    private void save(boolean solution) {
        save(solution, solution ? baseline : data);
    }

    private void save(boolean solution, PlanningCase source) {
        int token = epoch, c = candidate + 1, s = stage + 1;
        var original = solution ? pending : null;
        if (source == null)
            return;
        busy = true;
        try {
            record("export", Core.input.mouseX(), Core.input.mouseY(), solution ? "solution" : "original");
            var state = new PlanningCase.State(history());
            CompletableFuture.runAsync(() -> {
                try {
                    Path file = source.save(state, original, c, s);
                    Core.app.post(() -> {
                        if (token != epoch)
                            return;
                        busy = false;
                        if (!solution && source.plan.plan != null) {
                            pending = file;
                            baseline = source;
                            close();
                        }
                        Vars.ui.showInfo("Saved " + (solution ? "paired solution" : "planning case") + "\n" + file);
                    });
                } catch (Exception e) {
                    error(token, e);
                }
            });
        } catch (Exception e) {
            error(token, e);
        }
    }

    private PlanningCase baseline;

    private String details() {
        if (!active())
            return "";
        var v = frame().view;
        return (data.matches ? "" : "[scarlet]Replay differs[]  ")
                + (HeatmapGenerator.layout != data.plan ? "[orange]Snapshot[]  " : "") + "Candidate " + (candidate + 1)
                + "/" + data.trace.candidates.size() + "   " + current().decision + "\nStage " + (stage + 1) + "/"
                + current().stages.size() + "   " + frame().name + "\nCoverage " + v.coverage + "/" + data.plan.total
                + "   Links " + v.links.size()
                + (current().metrics.isEmpty() ? "" : "\nAssessment   " + current().metrics)
                + (data.trace.omitted > 0 ? "   Limited trace" : "");
    }

    boolean paired() {
        return pending != null;
    }

    void toggleButton(Table row, arc.scene.ui.ImageButton.ImageButtonStyle style) {
        var wrench = new arc.scene.style.TextureRegionDrawable(mindustry.gen.Icon.wrench.getRegion());
        row.button(wrench, style, 22, this::open).size(40).checked(b -> active()).disabled(b -> busy)
                .with(PlannerTooltip.text(active() ? "Close diagnostics"
                        : HeatmapGenerator.layout.plan == null && HeatmapGenerator.layout.snapshot != null
                                ? "Export the failed planning case"
                                : "Inspect the plan and export a case"))
                .get();

    }

    void pairControls(Table row) {
        row.button("Save solution", () -> save(true)).height(46).disabled(b -> busy).visible(() -> pending != null);

        row.button("Finish case", () -> {
            pending = null;
            baseline = null;
            mod.ui.PlannerNotice.show("Case closed. Saved files kept.", 3f);
        }).height(46).disabled(b -> busy);

    }

    void navigation(Table t, int width) {
        t.defaults().growX().pad(2);
        t.button("< Plan", mindustry.ui.Styles.defaultt, () -> select(candidate - 1)).height(42);
        t.button("Plan >", mindustry.ui.Styles.defaultt, () -> select(candidate + 1)).height(42);
        t.button("Winner", mindustry.ui.Styles.defaultt,
                () -> select(data.trace.candidates.indexOf(data.trace.selected))).height(42);
        t.row();
        t.button("< Stage", mindustry.ui.Styles.defaultt, () -> step(stage - 1)).height(42);
        t.button("Stage >", mindustry.ui.Styles.defaultt, () -> step(stage + 1)).height(42);

        t.button("Export", mindustry.ui.Styles.defaultt, () -> save(false)).height(42).disabled(b -> busy);
        t.row();

        t.label(() -> mod.planning.PlanningActivity.current.display()).wrap().width(width - 10).fontScale(.8f)
                .colspan(3).row();
        t.table(mindustry.ui.Styles.black3,
                info -> info.label(this::details).wrap().width(width - 10).pad(4).left().fontScale(.83f)).colspan(3);
    }

    void installTooltip() {
        bubble = new Table(mindustry.gen.Tex.button);
        bubble.visible = false;
        bubble.touchable = Touchable.disabled;
        label = bubble.add("").pad(8).get();
        Core.scene.add(bubble);
    }

    private arc.scene.ui.Label label;

    void updateTooltip() {
        String info = active() && renderer.visible() && !Vars.state.isMenu() && !Core.scene.hasMouse() ? hover() : null;
        bubble.visible = info != null;
        if (info != null) {
            if (!info.contentEquals(label.getText())) {
                label.setText(info);
                bubble.pack();
            }
            HudPlacement.place(bubble,
                    Math.max(0, Math.min(Core.input.mouseX() + 18, Core.graphics.getWidth() - bubble.getWidth())),
                    Math.max(0, Math.min(Core.input.mouseY() + 18, Core.graphics.getHeight() - bubble.getHeight())));
        }

    }

    void remove() {
        reset();
        if (bubble != null)
            bubble.remove();
    }

    private TransportNetwork network;
    private long revision = -1;

    private String existingLoad(int x, int y) {
        var b = Vars.world.build(x, y);
        if (b == null || b.team != Vars.player.team()
                || !(b.block instanceof mindustry.world.blocks.distribution.Conveyor))
            return "";
        if (network == null || revision != HeatmapGenerator.changeVersion()) {
            network = new TransportNetwork();
            revision = HeatmapGenerator.changeVersion();
        }
        return "\nExisting estimate " + FlowLabels.number(network.estimatedLoad(b)) + "/s";
    }

    private String hover() {
        int x = Math.round(Core.input.mouseWorldX() / Vars.tilesize),
                y = Math.round(Core.input.mouseWorldY() / Vars.tilesize);
        var f = frame();
        var g = data.plan.input;
        for (int[] a : f.view.placements) {
            int u = a[0] + g.offset, v = a[1] + g.offset;
            if (x >= u && x < u + g.side && y >= v && y < v + g.side) {
                int count = g.score[(v - g.bottom) * g.width + u - g.left];
                return data.plan.drill.localizedName + "  " + a[0] + ", " + a[1] + "\nOre tiles " + count
                        + "   Estimated " + arc.util.Strings.fixed(count * g.unitRate, 2) + "/s";
            }
        }
        int i = 0;
        for (int[] a : f.view.links) {
            if (a[0] == x && a[1] == y) {
                String name = new String[] { "Conveyor", "Bridge sender", "Junction", "Bridge receiver" }[a[5]];
                String first = f.name;
                for (int j = 0; j <= stage; j++) {
                    boolean found = false;
                    for (int[] b : current().stages.get(j).view.links)
                        if (Arrays.equals(a, b)) {
                            found = true;
                            break;
                        }
                    if (found) {
                        first = current().stages.get(j).name;
                        break;
                    }
                }
                return name + "  " + x + ", " + y + "  ->  " + a[2] + ", " + a[3] + "\nFirst recorded in " + first
                        + existingLoad(x, y) + (f.demand == null ? ""
                                : "\nEstimated incoming " + arc.util.Strings.fixed(f.demand[i], 2) + "/s");
            }
            i++;
        }
        return null;
    }
}
