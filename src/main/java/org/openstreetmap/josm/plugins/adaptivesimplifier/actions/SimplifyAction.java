/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 * Copyright (c) 2026 JOSM Plugin Builder
 */
package org.openstreetmap.josm.plugins.adaptivesimplifier.actions;
import org.openstreetmap.josm.actions.JosmAction;
import org.openstreetmap.josm.data.UndoRedoHandler;
import org.openstreetmap.josm.data.coor.LatLon;
import org.openstreetmap.josm.data.osm.*;
import org.openstreetmap.josm.gui.*;
import org.openstreetmap.josm.spi.preferences.Config;
import org.openstreetmap.josm.tools.Shortcut;
import javax.swing.*;
import java.awt.event.KeyEvent;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.stream.IntStream;
import static org.openstreetmap.josm.tools.I18n.tr;

public class SimplifyAction extends JosmAction {
    public SimplifyAction() {
        super(tr("Adaptive Simplifier"), "adaptive-simplifier", tr("Adaptive Simplifier"),
              Shortcut.registerShortcut("mytools:adaptive_simplify", tr("Mytools: {0}", tr("Adaptive Simplifier")),
              KeyEvent.VK_Y, Shortcut.CTRL_SHIFT), true);
        putValue(Action.ACCELERATOR_KEY, getShortcut().getKeyStroke());
    }

    @Override
    public void actionPerformed(java.awt.event.ActionEvent e) {
        DataSet ds = MainApplication.getLayerManager().getEditDataSet();
        if (ds == null) return;
        List<Way> ways = new ArrayList<>(ds.getSelectedWays());
        if (ways.isEmpty()) {
            JOptionPane.showMessageDialog(MainApplication.getMainFrame(), tr("No ways selected to simplify."));
            return;
        }
        double lastThr = clamp(Config.getPref().getDouble("adaptivesimplifier.threshold", 0.2), 0.01, 100.0);
        boolean lastMergeEnabled = Config.getPref().getBoolean("adaptivesimplifier.merge.enabled", false);
        double lastMergeThr = clamp(Config.getPref().getDouble("adaptivesimplifier.merge.threshold", 0.1), 0.01, 100.0);
        boolean lastPriorityEnabled = Config.getPref().getBoolean("adaptivesimplifier.priority.enabled", false);
        double lastReuseRadiusKm = sanitizeMin(Config.getPref().getDouble("adaptivesimplifier.priority.radius_km", 1.0), 0.0, 1.0);

        JSpinner spinner = new JSpinner(new SpinnerNumberModel(lastThr, 0.01, 100.0, 0.05));
        setupAutoClamp(spinner, 0.01, 100.0);
        JCheckBox mergeCheckbox = new JCheckBox(tr("Merge nearby nodes"), lastMergeEnabled);
        JSpinner mergeSpinner = new JSpinner(new SpinnerNumberModel(lastMergeThr, 0.01, 100.0, 0.05));
        setupAutoClamp(mergeSpinner, 0.01, 100.0);
        JCheckBox priorityCheckbox = new JCheckBox(tr("Priority to preserve author nodes"), lastPriorityEnabled);
        JSpinner reuseSpinner = new JSpinner(new SpinnerNumberModel(lastReuseRadiusKm, 0.0, null, 0.1));
        reuseSpinner.setEditor(new JSpinner.NumberEditor(reuseSpinner, "0.0"));
        String reuseTooltip = tr("0 km - nodes from the current way");
        reuseSpinner.setToolTipText(reuseTooltip);
        ((JSpinner.DefaultEditor) reuseSpinner.getEditor()).getTextField().setToolTipText(reuseTooltip);
        setupAutoClamp(reuseSpinner, 0.0, null);

        mergeSpinner.setEnabled(lastMergeEnabled);
        mergeCheckbox.addActionListener(ev -> mergeSpinner.setEnabled(mergeCheckbox.isSelected()));
        reuseSpinner.setEnabled(lastPriorityEnabled);
        priorityCheckbox.addActionListener(ev -> reuseSpinner.setEnabled(priorityCheckbox.isSelected()));

        JPanel panel = new JPanel(new java.awt.GridBagLayout());
        java.awt.GridBagConstraints gbc = new java.awt.GridBagConstraints();
        gbc.gridx = 0; gbc.gridy = 0; gbc.anchor = java.awt.GridBagConstraints.WEST; gbc.insets = new java.awt.Insets(2, 2, 2, 5);
        panel.add(new JLabel(tr("Threshold (meters):")), gbc);
        gbc.gridx = 1; gbc.gridy = 0; gbc.fill = java.awt.GridBagConstraints.HORIZONTAL; gbc.weightx = 1.0; gbc.insets = new java.awt.Insets(2, 2, 2, 2);
        panel.add(spinner, gbc);

        gbc.gridx = 0; gbc.gridy = 1; gbc.gridwidth = 2; gbc.fill = java.awt.GridBagConstraints.HORIZONTAL; gbc.weightx = 0.0; gbc.insets = new java.awt.Insets(2, 2, 2, 2);
        panel.add(mergeCheckbox, gbc);
        gbc.gridx = 0; gbc.gridy = 2; gbc.gridwidth = 1; gbc.fill = java.awt.GridBagConstraints.NONE; gbc.weightx = 0.0; gbc.insets = new java.awt.Insets(2, 2, 2, 5);
        panel.add(new JLabel(tr("Merge threshold (meters):")), gbc);
        gbc.gridx = 1; gbc.gridy = 2; gbc.fill = java.awt.GridBagConstraints.HORIZONTAL; gbc.weightx = 1.0; gbc.insets = new java.awt.Insets(2, 2, 2, 2);
        panel.add(mergeSpinner, gbc);

        gbc.gridx = 0; gbc.gridy = 3; gbc.gridwidth = 2; gbc.fill = java.awt.GridBagConstraints.HORIZONTAL; gbc.weightx = 0.0; gbc.insets = new java.awt.Insets(2, 2, 2, 2);
        panel.add(priorityCheckbox, gbc);
        gbc.gridx = 0; gbc.gridy = 4; gbc.gridwidth = 1; gbc.fill = java.awt.GridBagConstraints.NONE; gbc.weightx = 0.0; gbc.insets = new java.awt.Insets(2, 2, 2, 5);
        JLabel reuseLabel = new JLabel(tr("Author node radius (km):"));
        reuseLabel.setToolTipText(reuseTooltip);
        panel.add(reuseLabel, gbc);
        gbc.gridx = 1; gbc.gridy = 4; gbc.fill = java.awt.GridBagConstraints.HORIZONTAL; gbc.weightx = 1.0; gbc.insets = new java.awt.Insets(2, 2, 2, 2);
        panel.add(reuseSpinner, gbc);

        int res = JOptionPane.showConfirmDialog(MainApplication.getMainFrame(), panel, tr("Simplification settings"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (res == JOptionPane.OK_OPTION) {
            try {
                spinner.commitEdit();
                mergeSpinner.commitEdit();
                reuseSpinner.commitEdit();
            } catch (Exception ignored) {}
            ds.setSelected(ways);
            double threshold = (Double) spinner.getValue();
            boolean mergeEnabled = mergeCheckbox.isSelected();
            double mergeThreshold = (Double) mergeSpinner.getValue();
            boolean priorityEnabled = priorityCheckbox.isSelected();
            double reuseRadiusKm = sanitizeMin(((Number) reuseSpinner.getValue()).doubleValue(), 0.0, 1.0);
            Config.getPref().putDouble("adaptivesimplifier.threshold", threshold);
            Config.getPref().putBoolean("adaptivesimplifier.merge.enabled", mergeEnabled);
            Config.getPref().putDouble("adaptivesimplifier.merge.threshold", mergeThreshold);
            Config.getPref().putBoolean("adaptivesimplifier.priority.enabled", priorityEnabled);
            Config.getPref().putDouble("adaptivesimplifier.priority.radius_km", reuseRadiusKm);
            runSimplification(ds, ways, threshold, mergeEnabled, mergeThreshold, priorityEnabled, reuseRadiusKm);
        }
    }

    private void runSimplification(DataSet ds, List<Way> ways, double threshold, boolean mergeEnabled, double mergeThreshold, boolean priorityEnabled, double reuseRadiusKm) {
        Set<Way> selectedWaysSet = new HashSet<>(ways);
        List<WaySnapshot> snapshots = new ArrayList<>(ways.size());
        Map<Node, LatLon> origCoors = new HashMap<>();
        Map<Node, Boolean> origModified = new HashMap<>();
        Set<Node> protectedNodes = new HashSet<>();
        Set<Node> canDeleteNodes = new HashSet<>();
        Set<Node> reusableAuthors = new HashSet<>();
        Set<Node> replaceableLocals = new HashSet<>();
        Set<Node> allOriginalNodes = new HashSet<>();
        long totalNodesLong = 0L;

        for (Way way : ways) {
            List<Node> nodes = new ArrayList<>(way.getNodes());
            snapshots.add(new WaySnapshot(way, nodes, way.isModified()));
            totalNodesLong += nodes.size();
            for (Node n : nodes) {
                if (allOriginalNodes.add(n)) {
                    origCoors.put(n, n.getCoor());
                    origModified.put(n, n.isModified());
                    boolean isTagged = n.isTagged();
                    int parentWayCount = 0;
                    boolean inRelation = false;
                    boolean hasExternalWay = false;
                    for (OsmPrimitive ref : n.getReferrers()) {
                        if (ref instanceof Way) {
                            parentWayCount++;
                            if (!selectedWaysSet.contains(ref)) {
                                hasExternalWay = true;
                            }
                        } else if (ref instanceof Relation) {
                            inRelation = true;
                        }
                    }
                    if (isTagged || parentWayCount > 1 || inRelation) {
                        protectedNodes.add(n);
                    }
                    if (!hasExternalWay && !isTagged && !inRelation) {
                        canDeleteNodes.add(n);
                        if (n.getId() > 0) {
                            reusableAuthors.add(n);
                        } else {
                            replaceableLocals.add(n);
                        }
                    }
                }
            }
        }

        final long totalNodes = Math.max(1L, totalNodesLong);

        JDialog pd = new JDialog(MainApplication.getMainFrame(), tr("Simplifying lines..."), false);
        pd.setResizable(false);
        pd.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        JProgressBar bar = new JProgressBar(0, 100);
        bar.setValue(0);
        bar.setStringPainted(true);
        bar.setPreferredSize(new java.awt.Dimension(300, 22));
        JButton cancelBtn = new JButton(tr("Cancel"));

        JPanel progressPanel = new JPanel(new java.awt.GridBagLayout());
        progressPanel.setBorder(BorderFactory.createEmptyBorder(15, 15, 15, 15));
        java.awt.GridBagConstraints gbc = new java.awt.GridBagConstraints();
        gbc.gridx = 0;
        gbc.fill = java.awt.GridBagConstraints.HORIZONTAL;
        gbc.weightx = 1.0;
        gbc.gridy = 0;
        gbc.insets = new java.awt.Insets(0, 0, 12, 0);
        progressPanel.add(bar, gbc);
        gbc.gridy = 1;
        gbc.fill = java.awt.GridBagConstraints.NONE;
        gbc.anchor = java.awt.GridBagConstraints.CENTER;
        progressPanel.add(cancelBtn, gbc);
        pd.add(progressPanel);
        pd.pack();
        pd.setLocationRelativeTo(MainApplication.getMainFrame());

        SwingWorker<BulkSimplifyCommand, Integer> worker = new SwingWorker<BulkSimplifyCommand, Integer>() {
            @Override
            protected BulkSimplifyCommand doInBackground() {
                int wayCount = snapshots.size();
                WayResult[] results = new WayResult[wayCount];
                AtomicLong doneNodes = new AtomicLong(0L);
                boolean willRunPass2 = priorityEnabled && reuseRadiusKm > 0.0;
                int phase1End = !priorityEnabled ? 100 : (willRunPass2 ? 25 : 75);
                int pass1End = willRunPass2 ? 35 : 99;

                IntStream.range(0, wayCount).parallel().forEach(idx -> {
                    if (isCancelled()) return;
                    WaySnapshot snap = snapshots.get(idx);
                    Map<Node, LatLon> localMoved = new HashMap<>();
                    List<Node> result = snap.origNodes;

                    result = simplifyPointByPoint(result, threshold, localMoved, origCoors, protectedNodes, this::isCancelled);
                    if (result == null || isCancelled()) return;

                    if (mergeEnabled) {
                        boolean merged;
                        do {
                            int beforeMerge = result.size();
                            result = mergeNearbyNodes(result, mergeThreshold, localMoved, origCoors, protectedNodes, priorityEnabled, this::isCancelled);
                            if (result == null || isCancelled()) return;
                            merged = result.size() < beforeMerge;
                            if (merged) {
                                int beforeSimp = result.size();
                                result = simplifyPointByPoint(result, threshold, localMoved, origCoors, protectedNodes, this::isCancelled);
                                if (result == null || isCancelled()) return;
                                if (result.size() == beforeSimp) {
                                    break;
                                }
                            }
                        } while (merged);
                    }

                    results[idx] = new WayResult(snap, result, localMoved);
                    long done = doneNodes.addAndGet(snap.origNodes.size());
                    publish(Math.min(phase1End, (int) (done * phase1End / totalNodes)));
                });

                if (isCancelled()) return null;

                Map<Way, List<Node>> wayMap = new HashMap<>(wayCount);
                Map<Way, WaySnapshot> snapshotByWay = new HashMap<>(wayCount);
                Map<Node, LatLon> movedCoors = new HashMap<>();
                for (WayResult wr : results) {
                    if (wr == null) return null;
                    snapshotByWay.put(wr.snapshot.way, wr.snapshot);
                    wayMap.put(wr.snapshot.way, wr.nodes);
                    if (!wr.movedCoors.isEmpty()) {
                        movedCoors.putAll(wr.movedCoors);
                    }
                }

                if (priorityEnabled) {
                    Set<Node> keptNodesSet = new HashSet<>();
                    for (List<Node> list : wayMap.values()) {
                        keptNodesSet.addAll(list);
                    }
                    Set<Node> availablePool = new HashSet<>(reusableAuthors.size());
                    for (Node n : reusableAuthors) {
                        if (!keptNodesSet.contains(n)) {
                            availablePool.add(n);
                        }
                    }

                    Map<Node, Node> replacementMap = new HashMap<>();
                    int safeWayCount = Math.max(1, wayCount);
                    int pass1Span = pass1End - phase1End;
                    for (int wi = 0; wi < wayCount; wi++) {
                        if ((wi & 0x3F) == 0) {
                            if (isCancelled()) return null;
                            publish(phase1End + (int) ((wi * (long) pass1Span) / safeWayCount));
                        }
                        if (availablePool.isEmpty()) break;
                        WaySnapshot snap = snapshots.get(wi);
                        List<Node> kept = wayMap.get(snap.way);

                        List<Node> wayPool = null;
                        Set<Node> wayPoolSeen = null;
                        LocalProjection wayProj = null;
                        double[] wx = null, wy = null;

                        for (Node newNode : kept) {
                            if (!replaceableLocals.contains(newNode) || replacementMap.containsKey(newNode)) continue;
                            if (wayPool == null) {
                                wayPool = new ArrayList<>();
                                wayPoolSeen = new HashSet<>();
                                for (Node origN : snap.origNodes) {
                                    if (availablePool.contains(origN) && wayPoolSeen.add(origN)) {
                                        wayPool.add(origN);
                                    }
                                }
                                if (wayPool.isEmpty()) break;
                                wayProj = new LocalProjection(origCoors.get(wayPool.get(0)));
                                wx = new double[wayPool.size()];
                                wy = new double[wayPool.size()];
                                for (int pi = 0; pi < wayPool.size(); pi++) {
                                    LatLon pCoor = origCoors.get(wayPool.get(pi));
                                    wx[pi] = wayProj.toX(pCoor);
                                    wy[pi] = wayProj.toY(pCoor);
                                }
                            }
                            if (wayPool.isEmpty()) break;
                            LatLon newCoor = getEffectiveCoor(newNode, movedCoors, origCoors);
                            double nx = wayProj.toX(newCoor);
                            double ny = wayProj.toY(newCoor);
                            int bestIdx = -1;
                            double bestDistSq = Double.POSITIVE_INFINITY;
                            for (int pi = 0; pi < wayPool.size(); pi++) {
                                double dx = wx[pi] - nx;
                                double dy = wy[pi] - ny;
                                double dSq = dx * dx + dy * dy;
                                if (dSq < bestDistSq) {
                                    bestDistSq = dSq;
                                    bestIdx = pi;
                                }
                            }
                            if (bestIdx >= 0) {
                                int lastIdx = wayPool.size() - 1;
                                if (bestIdx != lastIdx) {
                                    wx[bestIdx] = wx[lastIdx];
                                    wy[bestIdx] = wy[lastIdx];
                                }
                                Node best = removeSwap(wayPool, bestIdx);
                                availablePool.remove(best);
                                replacementMap.put(newNode, best);
                            }
                        }
                    }
                    publish(pass1End);

                    if (reuseRadiusKm > 0.0 && !availablePool.isEmpty()) {
                        double maxOtherWayDist = reuseRadiusKm * 1000.0;
                        List<Node> poolList = new ArrayList<>(availablePool);
                        int poolSize = poolList.size();
                        LocalProjection poolProj = new LocalProjection(origCoors.get(poolList.get(0)));
                        double[] px = new double[poolSize];
                        double[] py = new double[poolSize];
                        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE;
                        double maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
                        for (int pi = 0; pi < poolSize; pi++) {
                            LatLon ll = origCoors.get(poolList.get(pi));
                            double x = poolProj.toX(ll);
                            double y = poolProj.toY(ll);
                            px[pi] = x;
                            py[pi] = y;
                            if (x < minX) minX = x;
                            if (x > maxX) maxX = x;
                            if (y < minY) minY = y;
                            if (y > maxY) maxY = y;
                        }
                        SpatialPointIndex poolIndex = new SpatialPointIndex(px, py, minX, minY, maxX, maxY);

                        int pass2Span = 99 - pass1End;
                        for (int wi = 0; wi < wayCount; wi++) {
                            if ((wi & 0x3F) == 0) {
                                if (isCancelled()) return null;
                                publish(pass1End + (int) ((wi * (long) pass2Span) / safeWayCount));
                            }
                            if (poolIndex.remaining == 0) break;
                            WaySnapshot snap = snapshots.get(wi);
                            for (Node newNode : wayMap.get(snap.way)) {
                                if (!replaceableLocals.contains(newNode) || replacementMap.containsKey(newNode)) continue;
                                LatLon newCoor = getEffectiveCoor(newNode, movedCoors, origCoors);
                                int bestIdx = poolIndex.findAndConsumeNearest(
                                    poolProj.toX(newCoor), poolProj.toY(newCoor), maxOtherWayDist
                                );
                                if (bestIdx >= 0) {
                                    replacementMap.put(newNode, poolList.get(bestIdx));
                                    if (poolIndex.remaining == 0) break;
                                }
                            }
                        }
                    }
                    publish(99);

                    if (!replacementMap.isEmpty()) {
                        wayMap.replaceAll((way, nodes) -> {
                            List<Node> updated = new ArrayList<>(nodes.size());
                            for (Node n : nodes) {
                                updated.add(replacementMap.getOrDefault(n, n));
                            }
                            return updated;
                        });
                        for (Map.Entry<Node, Node> entry : replacementMap.entrySet()) {
                            LatLon target = getEffectiveCoor(entry.getKey(), movedCoors, origCoors);
                            movedCoors.put(entry.getValue(), target);
                        }
                    }
                }

                Set<Node> nodesToKeep = new HashSet<>();
                for (List<Node> l : wayMap.values()) nodesToKeep.addAll(l);

                Set<Node> existingNodesToDelete = new HashSet<>();
                Set<Node> newNodesToRemove = new HashSet<>();
                for (Node n : allOriginalNodes) {
                    if (!nodesToKeep.contains(n) && canDeleteNodes.contains(n)) {
                        if (n.getId() > 0) {
                            existingNodesToDelete.add(n);
                        } else {
                            newNodesToRemove.add(n);
                        }
                    }
                }

                publish(100);
                return isCancelled() ? null : new BulkSimplifyCommand(
                    ds, wayMap, snapshotByWay, existingNodesToDelete, newNodesToRemove, movedCoors, origCoors, origModified
                );
            }

            @Override
            protected void process(List<Integer> chunks) {
                if (!chunks.isEmpty()) {
                    int val = chunks.get(chunks.size() - 1);
                    if (val > bar.getValue()) {
                        bar.setValue(val);
                    }
                }
            }

            @Override
            protected void done() {
                pd.dispose();
                try {
                    BulkSimplifyCommand cmd = get();
                    if (cmd != null && cmd.hasChanges()) {
                        UndoRedoHandler.getInstance().add(cmd);
                        JOptionPane.showMessageDialog(MainApplication.getMainFrame(), tr("Simplified {0} ways, removed {1} nodes.", cmd.getChangedCount(), cmd.getDeletedNodesCount()));
                    }
                } catch (CancellationException ignored) {
                } catch (Exception ex) {
                    JOptionPane.showMessageDialog(
                        MainApplication.getMainFrame(),
                        ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName(),
                        tr("Error"),
                        JOptionPane.ERROR_MESSAGE
                    );
                }
            }
        };

        cancelBtn.addActionListener(ae -> worker.cancel(true));
        pd.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosing(java.awt.event.WindowEvent e) {
                worker.cancel(true);
            }
        });
        pd.setVisible(true);
        worker.execute();
    }

    private static Node removeSwap(List<Node> list, int idx) {
        Node removed = list.get(idx);
        int lastIdx = list.size() - 1;
        if (idx != lastIdx) {
            list.set(idx, list.get(lastIdx));
        }
        list.remove(lastIdx);
        return removed;
    }

    private static double clamp(double val, double min, double max) {
        return Double.isFinite(val) ? Math.max(min, Math.min(max, val)) : min;
    }

    private static double sanitizeMin(double val, double min, double fallback) {
        return Double.isFinite(val) ? Math.max(min, val) : fallback;
    }

    private static boolean coordsNearlyEqual(LatLon a, LatLon b) {
        return Math.abs(a.lat() - b.lat()) <= 1e-9 && Math.abs(a.lon() - b.lon()) <= 1e-9;
    }

    private static final class WaySnapshot {
        final Way way;
        final List<Node> origNodes;
        final boolean oldModified;

        WaySnapshot(Way way, List<Node> origNodes, boolean oldModified) {
            this.way = way;
            this.origNodes = origNodes;
            this.oldModified = oldModified;
        }
    }

    private static final class WayResult {
        final WaySnapshot snapshot;
        final List<Node> nodes;
        final Map<Node, LatLon> movedCoors;

        WayResult(WaySnapshot snapshot, List<Node> nodes, Map<Node, LatLon> movedCoors) {
            this.snapshot = snapshot;
            this.nodes = nodes;
            this.movedCoors = movedCoors;
        }
    }

    private static final class LocalProjection {
        final double lat0;
        final double lon0;
        final double metersPerDegLat;
        final double metersPerDegLon;

        LocalProjection(LatLon origin) {
            this.lat0 = origin.lat();
            this.lon0 = origin.lon();
            double latRad = Math.toRadians(lat0);
            this.metersPerDegLat = 111132.92 - 559.82 * Math.cos(2.0 * latRad) + 1.175 * Math.cos(4.0 * latRad);
            double lonFactor = 111412.84 * Math.cos(latRad) - 93.5 * Math.cos(3.0 * latRad);
            this.metersPerDegLon = Math.abs(lonFactor) < 1e-3 ? 1e-3 : lonFactor;
        }

        double toX(LatLon ll) {
            double dLon = ll.lon() - lon0;
            if (dLon > 180.0) dLon -= 360.0;
            else if (dLon < -180.0) dLon += 360.0;
            return dLon * metersPerDegLon;
        }

        double toY(LatLon ll) {
            return (ll.lat() - lat0) * metersPerDegLat;
        }
    }

    private static final class SpatialPointIndex {
        private final double[] px;
        private final double[] py;
        private final double minX;
        private final double minY;
        private final double cellSize;
        private final int gridW;
        private final int gridH;
        private final int[] head;
        private final int[] next;
        private final boolean[] used;
        int remaining;

        SpatialPointIndex(double[] px, double[] py, double minX, double minY, double maxX, double maxY) {
            this.px = px;
            this.py = py;
            this.minX = minX;
            this.minY = minY;
            int n = px.length;
            this.remaining = n;
            double spanX = Math.max(1.0, maxX - minX);
            double spanY = Math.max(1.0, maxY - minY);
            double estCell = Math.sqrt((spanX * spanY) / Math.max(1, n)) * 2.0;
            double minCell = Math.max(spanX, spanY) / 512.0;
            this.cellSize = Math.max(1e-3, Math.max(estCell, minCell));
            this.gridW = Math.min(512, Math.max(1, (int) Math.ceil(spanX / cellSize)));
            this.gridH = Math.min(512, Math.max(1, (int) Math.ceil(spanY / cellSize)));
            this.head = new int[gridW * gridH];
            Arrays.fill(head, -1);
            this.next = new int[n];
            this.used = new boolean[n];
            for (int i = 0; i < n; i++) {
                int cx = clampInt((int) ((px[i] - minX) / cellSize), 0, gridW - 1);
                int cy = clampInt((int) ((py[i] - minY) / cellSize), 0, gridH - 1);
                int cell = cx * gridH + cy;
                next[i] = head[cell];
                head[cell] = i;
            }
        }

        private static int clampInt(int v, int lo, int hi) {
            return v < lo ? lo : (v > hi ? hi : v);
        }

        int findAndConsumeNearest(double tx, double ty, double maxDist) {
            if (remaining <= 0) return -1;
            double maxDistSq = maxDist * maxDist;
            int qx = clampInt((int) ((tx - minX) / cellSize), 0, gridW - 1);
            int qy = clampInt((int) ((ty - minY) / cellSize), 0, gridH - 1);
            int maxRingByGrid = Math.max(Math.max(qx, gridW - 1 - qx), Math.max(qy, gridH - 1 - qy));
            int maxRingByDist = (int) Math.ceil(maxDist / cellSize) + 1;
            int maxRing = Math.min(maxRingByGrid, Math.max(0, maxRingByDist));

            int bestIdx = -1;
            double bestDistSq = maxDistSq;

            for (int ring = 0; ring <= maxRing; ring++) {
                if (ring > 0) {
                    double dLeft = (qx - ring + 1 > 0) ? Math.max(0.0, tx - (minX + (qx - ring + 1) * cellSize)) : Double.POSITIVE_INFINITY;
                    double dRight = (qx + ring - 1 < gridW - 1) ? Math.max(0.0, (minX + (qx + ring) * cellSize) - tx) : Double.POSITIVE_INFINITY;
                    double dDown = (qy - ring + 1 > 0) ? Math.max(0.0, ty - (minY + (qy - ring + 1) * cellSize)) : Double.POSITIVE_INFINITY;
                    double dUp = (qy + ring - 1 < gridH - 1) ? Math.max(0.0, (minY + (qy + ring) * cellSize) - ty) : Double.POSITIVE_INFINITY;
                    double minEdge = Math.min(Math.min(dLeft, dRight), Math.min(dDown, dUp));
                    if (minEdge * minEdge > bestDistSq) break;
                }

                if (ring == 0) {
                    int cell = qx * gridH + qy;
                    for (int idx = head[cell]; idx != -1; idx = next[idx]) {
                        if (used[idx]) continue;
                        double dx = px[idx] - tx;
                        double dy = py[idx] - ty;
                        double dSq = dx * dx + dy * dy;
                        if (dSq <= bestDistSq) {
                            if (bestIdx == -1 || dSq < bestDistSq) {
                                bestDistSq = dSq;
                                bestIdx = idx;
                            }
                        }
                    }
                } else {
                    int xLo = Math.max(0, qx - ring);
                    int xHi = Math.min(gridW - 1, qx + ring);
                    int yLo = Math.max(0, qy - ring);
                    int yHi = Math.min(gridH - 1, qy + ring);

                    if (qy - ring >= 0) {
                        int gy = qy - ring;
                        for (int gx = xLo; gx <= xHi; gx++) {
                            int cell = gx * gridH + gy;
                            for (int idx = head[cell]; idx != -1; idx = next[idx]) {
                                if (used[idx]) continue;
                                double dx = px[idx] - tx;
                                double dy = py[idx] - ty;
                                double dSq = dx * dx + dy * dy;
                                if (dSq <= bestDistSq && (bestIdx == -1 || dSq < bestDistSq)) {
                                    bestDistSq = dSq;
                                    bestIdx = idx;
                                }
                            }
                        }
                    }
                    if (qy + ring < gridH) {
                        int gy = qy + ring;
                        for (int gx = xLo; gx <= xHi; gx++) {
                            int cell = gx * gridH + gy;
                            for (int idx = head[cell]; idx != -1; idx = next[idx]) {
                                if (used[idx]) continue;
                                double dx = px[idx] - tx;
                                double dy = py[idx] - ty;
                                double dSq = dx * dx + dy * dy;
                                if (dSq <= bestDistSq && (bestIdx == -1 || dSq < bestDistSq)) {
                                    bestDistSq = dSq;
                                    bestIdx = idx;
                                }
                            }
                        }
                    }
                    int innerYLo = (qy - ring >= 0) ? (yLo + 1) : yLo;
                    int innerYHi = (qy + ring < gridH) ? (yHi - 1) : yHi;
                    if (qx - ring >= 0) {
                        int colOffset = (qx - ring) * gridH;
                        for (int gy = innerYLo; gy <= innerYHi; gy++) {
                            for (int idx = head[colOffset + gy]; idx != -1; idx = next[idx]) {
                                if (used[idx]) continue;
                                double dx = px[idx] - tx;
                                double dy = py[idx] - ty;
                                double dSq = dx * dx + dy * dy;
                                if (dSq <= bestDistSq && (bestIdx == -1 || dSq < bestDistSq)) {
                                    bestDistSq = dSq;
                                    bestIdx = idx;
                                }
                            }
                        }
                    }
                    if (qx + ring < gridW) {
                        int colOffset = (qx + ring) * gridH;
                        for (int gy = innerYLo; gy <= innerYHi; gy++) {
                            for (int idx = head[colOffset + gy]; idx != -1; idx = next[idx]) {
                                if (used[idx]) continue;
                                double dx = px[idx] - tx;
                                double dy = py[idx] - ty;
                                double dSq = dx * dx + dy * dy;
                                if (dSq <= bestDistSq && (bestIdx == -1 || dSq < bestDistSq)) {
                                    bestDistSq = dSq;
                                    bestIdx = idx;
                                }
                            }
                        }
                    }
                }
            }

            if (bestIdx >= 0) {
                used[bestIdx] = true;
                remaining--;
            }
            return bestIdx;
        }
    }

    private static final class SegmentGrid {
        private final int gridDim;
        private final double minX, minY, cellW, cellH, padY;
        private final int maxCellsPerSegment;
        private final int[] head;
        private int[] nodeSeg;
        private int[] nodeNext;
        private int nodeCount = 0;
        private final int[] seenStamp;
        private int stamp = 1;
        private int[] oversized = new int[16];
        private int oversizedCount = 0;
        private final boolean[] inOversized;

        SegmentGrid(int gridDim, int segCount, double minX, double minY, double cellW, double cellH) {
            this.gridDim = gridDim;
            this.minX = minX;
            this.minY = minY;
            this.cellW = cellW;
            this.cellH = cellH;
            this.padY = cellH * 1e-9;
            this.maxCellsPerSegment = Math.max(16, gridDim * 2);
            this.head = new int[gridDim * gridDim];
            Arrays.fill(head, -1);
            int cap = Math.max(64, segCount * 2);
            this.nodeSeg = new int[cap];
            this.nodeNext = new int[cap];
            this.seenStamp = new int[Math.max(1, segCount + 1)];
            this.inOversized = new boolean[Math.max(1, segCount + 1)];
        }

        private int clampCell(int c) {
            return c < 0 ? 0 : (c >= gridDim ? gridDim - 1 : c);
        }

        private void addNode(int cellIdx, int seg) {
            if (nodeCount == nodeSeg.length) {
                int newCap = nodeSeg.length << 1;
                nodeSeg = Arrays.copyOf(nodeSeg, newCap);
                nodeNext = Arrays.copyOf(nodeNext, newCap);
            }
            nodeSeg[nodeCount] = seg;
            nodeNext[nodeCount] = head[cellIdx];
            head[cellIdx] = nodeCount++;
        }

        private void addOversized(int seg) {
            if (inOversized[seg]) return;
            inOversized[seg] = true;
            if (oversizedCount == oversized.length) {
                oversized = Arrays.copyOf(oversized, oversized.length << 1);
            }
            oversized[oversizedCount++] = seg;
        }

        void insertSegment(int segIdx, double p1x, double p1y, double p2x, double p2y) {
            if (inOversized[segIdx]) return;
            double ax = p1x, ay = p1y, bx = p2x, by = p2y;
            if (ax > bx) {
                ax = p2x; ay = p2y;
                bx = p1x; by = p1y;
            }
            int x1 = clampCell((int) ((ax - minX) / cellW));
            int x2 = clampCell((int) ((bx - minX) / cellW));
            int y1 = clampCell((int) ((Math.min(ay, by) - minY) / cellH));
            int y2 = clampCell((int) ((Math.max(ay, by) - minY) / cellH));
            if ((x2 - x1 + 1) + (y2 - y1 + 1) > maxCellsPerSegment) {
                addOversized(segIdx);
                return;
            }
            double dx = bx - ax;
            double dy = by - ay;
            for (int gx = x1; gx <= x2; gx++) {
                int gyStart, gyEnd;
                if (dx < 1e-12) {
                    gyStart = y1;
                    gyEnd = y2;
                } else {
                    double colLeft = minX + gx * cellW;
                    double colRight = minX + (gx + 1) * cellW;
                    double t0 = Math.max(0.0, (colLeft - ax) / dx);
                    double t1 = Math.min(1.0, (colRight - ax) / dx);
                    double y0 = ay + dy * t0;
                    double y1Val = ay + dy * t1;
                    gyStart = clampCell((int) ((Math.min(y0, y1Val) - padY - minY) / cellH));
                    gyEnd = clampCell((int) ((Math.max(y0, y1Val) + padY - minY) / cellH));
                }
                int colOffset = gx * gridDim;
                for (int gy = gyStart; gy <= gyEnd; gy++) {
                    addNode(colOffset + gy, segIdx);
                }
            }
        }

        boolean causesIntersection(
                int p, int nx, int removedIdx,
                double[] ex, double[] ey, int[] prev, int[] next, boolean[] removed,
                boolean isClosed, int n) {

            double p1x = ex[p], p1y = ey[p];
            double p2x = ex[nx], p2y = ey[nx];
            double ax = p1x, ay = p1y, bx = p2x, by = p2y;
            if (ax > bx) {
                ax = p2x; ay = p2y;
                bx = p1x; by = p1y;
            }
            int x1 = clampCell((int) ((ax - minX) / cellW));
            int x2 = clampCell((int) ((bx - minX) / cellW));
            int y1 = clampCell((int) ((Math.min(ay, by) - minY) / cellH));
            int y2 = clampCell((int) ((Math.max(ay, by) - minY) / cellH));

            if ((x2 - x1 + 1) + (y2 - y1 + 1) > maxCellsPerSegment) {
                int actP1 = isClosed ? p : 0;
                int start = actP1;
                do {
                    int actP2 = next[actP1];
                    if (actP2 < 0 || actP2 >= n) break;
                    if (actP1 != p && actP2 != p && actP1 != nx && actP2 != nx && actP1 != removedIdx && actP2 != removedIdx) {
                        if (segmentsIntersect(p1x, p1y, p2x, p2y, ex[actP1], ey[actP1], ex[actP2], ey[actP2])) {
                            return true;
                        }
                    }
                    actP1 = actP2;
                } while (isClosed ? (actP1 != start) : (actP1 < n - 1));
                return false;
            }

            if (++stamp == Integer.MAX_VALUE) {
                Arrays.fill(seenStamp, 0);
                stamp = 1;
            }

            double dx = bx - ax;
            double dy = by - ay;
            for (int gx = x1; gx <= x2; gx++) {
                int gyStart, gyEnd;
                if (dx < 1e-12) {
                    gyStart = y1;
                    gyEnd = y2;
                } else {
                    double colLeft = minX + gx * cellW;
                    double colRight = minX + (gx + 1) * cellW;
                    double t0 = Math.max(0.0, (colLeft - ax) / dx);
                    double t1 = Math.min(1.0, (colRight - ax) / dx);
                    double y0 = ay + dy * t0;
                    double y1Val = ay + dy * t1;
                    gyStart = clampCell((int) ((Math.min(y0, y1Val) - padY - minY) / cellH));
                    gyEnd = clampCell((int) ((Math.max(y0, y1Val) + padY - minY) / cellH));
                }
                int colOffset = gx * gridDim;
                for (int gy = gyStart; gy <= gyEnd; gy++) {
                    for (int curr = head[colOffset + gy]; curr != -1; curr = nodeNext[curr]) {
                        int actP1 = nodeSeg[curr];
                        while (removed[actP1]) {
                            actP1 = prev[actP1];
                        }
                        if (seenStamp[actP1] == stamp) continue;
                        seenStamp[actP1] = stamp;
                        int actP2 = next[actP1];
                        if (actP2 < 0 || actP2 >= n) continue;
                        if (actP1 == p || actP2 == p || actP1 == nx || actP2 == nx || actP1 == removedIdx || actP2 == removedIdx) {
                            continue;
                        }
                        if (segmentsIntersect(p1x, p1y, p2x, p2y, ex[actP1], ey[actP1], ex[actP2], ey[actP2])) {
                            return true;
                        }
                    }
                }
            }

            for (int k = 0; k < oversizedCount; k++) {
                int actP1 = oversized[k];
                while (removed[actP1]) {
                    actP1 = prev[actP1];
                }
                if (seenStamp[actP1] == stamp) continue;
                seenStamp[actP1] = stamp;
                int actP2 = next[actP1];
                if (actP2 < 0 || actP2 >= n) continue;
                if (actP1 == p || actP2 == p || actP1 == nx || actP2 == nx || actP1 == removedIdx || actP2 == removedIdx) {
                    continue;
                }
                if (segmentsIntersect(p1x, p1y, p2x, p2y, ex[actP1], ey[actP1], ex[actP2], ey[actP2])) {
                    return true;
                }
            }
            return false;
        }
    }

    private static class BulkSimplifyCommand extends org.openstreetmap.josm.command.Command {
        private final Map<Way, List<Node>> newWayNodes;
        private final Map<Way, List<Node>> oldWayNodes;
        private final Map<Way, Boolean> wayOldModified;
        private final Set<Node> existingNodesToDelete;
        private final Set<Node> newNodesToRemove;
        private final Map<Node, LatLon> nodeOldCoors;
        private final Map<Node, LatLon> nodeNewCoors;
        private final Map<Node, Boolean> nodeOldModified;
        private final int changedCount;
        private final int deletedNodesCount;

        public BulkSimplifyCommand(
                DataSet ds,
                Map<Way, List<Node>> wayMap,
                Map<Way, WaySnapshot> snapshotByWay,
                Set<Node> existingToDelete,
                Set<Node> newToRemove,
                Map<Node, LatLon> movedCoors,
                Map<Node, LatLon> origCoors,
                Map<Node, Boolean> origModified) {
            super(ds);
            this.newWayNodes = new HashMap<>();
            this.oldWayNodes = new HashMap<>();
            this.wayOldModified = new HashMap<>();
            this.existingNodesToDelete = existingToDelete;
            this.newNodesToRemove = newToRemove;
            this.deletedNodesCount = existingToDelete.size() + newToRemove.size();
            this.nodeOldCoors = new HashMap<>();
            this.nodeNewCoors = new HashMap<>();
            this.nodeOldModified = new HashMap<>();

            if (movedCoors != null) {
                for (Map.Entry<Node, LatLon> entry : movedCoors.entrySet()) {
                    Node n = entry.getKey();
                    if (existingToDelete.contains(n) || newToRemove.contains(n)) continue;
                    LatLon oldLl = origCoors.get(n);
                    LatLon newLl = entry.getValue();
                    if (oldLl != null && !coordsNearlyEqual(oldLl, newLl)) {
                        nodeOldCoors.put(n, oldLl);
                        nodeNewCoors.put(n, newLl);
                        nodeOldModified.put(n, Boolean.TRUE.equals(origModified.get(n)));
                    }
                }
            }

            int count = 0;
            for (Map.Entry<Way, List<Node>> entry : wayMap.entrySet()) {
                Way w = entry.getKey();
                WaySnapshot snap = snapshotByWay.get(w);
                List<Node> next = entry.getValue();
                if (!snap.origNodes.equals(next)) {
                    oldWayNodes.put(w, snap.origNodes);
                    newWayNodes.put(w, next);
                    wayOldModified.put(w, snap.oldModified);
                    count++;
                }
            }
            this.changedCount = count;
        }

        public boolean hasChanges() {
            return changedCount > 0 || deletedNodesCount > 0 || !nodeNewCoors.isEmpty();
        }

        public int getChangedCount() { return changedCount; }
        public int getDeletedNodesCount() { return deletedNodesCount; }

        @Override
        public boolean executeCommand() {
            DataSet ds = getAffectedDataSet();
            if (ds == null) return false;
            ds.beginUpdate();
            try {
                for (Map.Entry<Way, List<Node>> entry : oldWayNodes.entrySet()) {
                    Way w = entry.getKey();
                    w.setNodes(newWayNodes.get(w));
                    w.setModified(true);
                }
                for (Node n : existingNodesToDelete) {
                    n.setDeleted(true);
                }
                for (Node n : newNodesToRemove) {
                    if (n.getDataSet() != null) {
                        ds.removePrimitive(n);
                    }
                }
                for (Map.Entry<Node, LatLon> entry : nodeNewCoors.entrySet()) {
                    Node n = entry.getKey();
                    n.setCoor(entry.getValue());
                    n.setModified(true);
                }
            } finally {
                ds.endUpdate();
            }
            return true;
        }

        @Override
        public void undoCommand() {
            DataSet ds = getAffectedDataSet();
            if (ds == null) return;
            ds.beginUpdate();
            try {
                for (Node n : existingNodesToDelete) {
                    n.setDeleted(false);
                }
                for (Node n : newNodesToRemove) {
                    if (n.getDataSet() == null) {
                        ds.addPrimitive(n);
                    }
                    n.setDeleted(false);
                }
                for (Map.Entry<Node, LatLon> entry : nodeOldCoors.entrySet()) {
                    Node n = entry.getKey();
                    n.setCoor(entry.getValue());
                    n.setModified(Boolean.TRUE.equals(nodeOldModified.get(n)));
                }
                for (Map.Entry<Way, List<Node>> entry : oldWayNodes.entrySet()) {
                    Way w = entry.getKey();
                    w.setNodes(entry.getValue());
                    w.setModified(Boolean.TRUE.equals(wayOldModified.get(w)));
                }
            } finally {
                ds.endUpdate();
            }
        }

        @Override
        public void fillModifiedData(Collection<OsmPrimitive> m, Collection<OsmPrimitive> d, Collection<OsmPrimitive> a) {
            if (m != null) {
                m.addAll(oldWayNodes.keySet());
                m.addAll(nodeOldCoors.keySet());
            }
            if (d != null) {
                d.addAll(existingNodesToDelete);
            }
        }

        @Override
        public String getDescriptionText() { return tr("Adaptive Simplifier"); }

        @Override
        public Collection<OsmPrimitive> getParticipatingPrimitives() {
            Set<OsmPrimitive> all = new HashSet<>(oldWayNodes.keySet());
            all.addAll(existingNodesToDelete);
            all.addAll(newNodesToRemove);
            all.addAll(nodeOldCoors.keySet());
            return all;
        }
    }

    private static final class NodeEntry implements Comparable<NodeEntry> {
        final int index;
        final double importance;

        NodeEntry(int index, double importance) {
            this.index = index;
            this.importance = importance;
        }

        @Override
        public int compareTo(NodeEntry other) {
            int cmp = Double.compare(this.importance, other.importance);
            return (cmp != 0) ? cmp : Integer.compare(this.index, other.index);
        }
    }

    private List<Node> simplifyPointByPoint(
            List<Node> nodes,
            double threshold,
            Map<Node, LatLon> movedCoors,
            Map<Node, LatLon> origCoors,
            Set<Node> protectedNodes,
            BooleanSupplier checkCancelled) {

        boolean isClosed = nodes.size() > 2 && nodes.get(0) == nodes.get(nodes.size() - 1);
        int n = isClosed ? (nodes.size() - 1) : nodes.size();
        if (isClosed ? (n <= 3) : (n < 3)) return nodes;

        LocalProjection proj = new LocalProjection(getEffectiveCoor(nodes.get(0), movedCoors, origCoors));
        double[] ex = new double[n];
        double[] ey = new double[n];
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            LatLon ll = getEffectiveCoor(nodes.get(i), movedCoors, origCoors);
            ex[i] = proj.toX(ll);
            ey[i] = proj.toY(ll);
            if (ex[i] < minX) minX = ex[i];
            if (ex[i] > maxX) maxX = ex[i];
            if (ey[i] < minY) minY = ey[i];
            if (ey[i] > maxY) maxY = ey[i];
        }

        int gridDim = Math.min(128, Math.max(2, (int) Math.sqrt(n)));
        double cellW = (maxX - minX) / gridDim + 1e-9;
        double cellH = (maxY - minY) / gridDim + 1e-9;
        int segCount = isClosed ? n : (n - 1);
        SegmentGrid grid = new SegmentGrid(gridDim, segCount, minX, minY, cellW, cellH);
        for (int i = 0; i < segCount; i++) {
            int j = (i + 1) % n;
            grid.insertSegment(i, ex[i], ey[i], ex[j], ey[j]);
        }

        int[] prev = new int[n];
        int[] next = new int[n];
        double[] imp = new double[n];
        boolean[] removed = new boolean[n];
        double dynAngleThr = Math.max(150.0, 180.0 - threshold * 5.0);

        PriorityQueue<NodeEntry> pq = new PriorityQueue<>();
        for (int i = 0; i < n; i++) {
            prev[i] = isClosed ? ((i - 1 + n) % n) : (i - 1);
            next[i] = isClosed ? ((i + 1) % n) : (i + 1);
            if (isClosed || (i > 0 && i < n - 1)) {
                imp[i] = calculateImportance(i, prev[i], next[i], ex, ey, dynAngleThr);
                pq.add(new NodeEntry(i, imp[i]));
            }
        }

        int remaining = n;
        int steps = 0;
        while (!pq.isEmpty()) {
            if ((steps++ & 0x3FF) == 0 && checkCancelled != null && checkCancelled.getAsBoolean()) {
                return null;
            }
            if (isClosed && remaining <= 3) break;
            NodeEntry entry = pq.poll();
            int i = entry.index;
            if (removed[i]) continue;
            if (Double.compare(entry.importance, imp[i]) != 0) continue;
            if (imp[i] >= threshold) break;

            if (protectedNodes.contains(nodes.get(i))) continue;

            int p = prev[i];
            int nx = next[i];
            if (grid.causesIntersection(p, nx, i, ex, ey, prev, next, removed, isClosed, n)) continue;

            removed[i] = true;
            remaining--;
            next[p] = nx;
            prev[nx] = p;
            grid.insertSegment(p, ex[p], ey[p], ex[nx], ey[nx]);

            if (isClosed || p > 0) {
                imp[p] = calculateImportance(p, prev[p], next[p], ex, ey, dynAngleThr);
                pq.add(new NodeEntry(p, imp[p]));
            }
            if (isClosed || nx < n - 1) {
                imp[nx] = calculateImportance(nx, prev[nx], next[nx], ex, ey, dynAngleThr);
                pq.add(new NodeEntry(nx, imp[nx]));
            }
        }

        List<Node> result = new ArrayList<>(remaining + (isClosed ? 1 : 0));
        for (int i = 0; i < n; i++) {
            if (!removed[i]) result.add(nodes.get(i));
        }
        if (isClosed && result.size() >= 3) {
            result.add(result.get(0));
        }
        return result;
    }

    private static double calculateImportance(int i, int p, int nx, double[] ex, double[] ey, double dynAngleThr) {
        double angle = calculateAngleRaw(ex[p], ey[p], ex[i], ey[i], ex[nx], ey[nx]);
        if (angle < dynAngleThr) return Double.MAX_VALUE;
        double area = Math.abs((ex[p] - ex[i]) * (ey[nx] - ey[i]) - (ey[p] - ey[i]) * (ex[nx] - ex[i])) / 2.0;
        double base = Math.hypot(ex[p] - ex[nx], ey[p] - ey[nx]);
        double normImp = (base > 1e-6) ? area / base : 0.0;
        double curv = Math.max(0.0, 180.0 - angle);
        double factor = (curv < 2.0) ? 1.4 : (curv < 5.0) ? 1.2 : (curv < 15.0) ? 1.0 : (curv < 30.0) ? 0.8 : 0.6;
        return normImp / factor;
    }

    private List<Node> mergeNearbyNodes(
            List<Node> nodes,
            double mergeThreshold,
            Map<Node, LatLon> movedCoors,
            Map<Node, LatLon> origCoors,
            Set<Node> protectedNodes,
            boolean priorityEnabled,
            BooleanSupplier checkCancelled) {

        boolean isClosed = nodes.size() > 2 && nodes.get(0) == nodes.get(nodes.size() - 1);
        int minSize = isClosed ? 4 : 2;
        if (nodes.size() <= minSize) return nodes;

        List<Node> result = new ArrayList<>(nodes);
        int count = result.size();
        LocalProjection proj = new LocalProjection(getEffectiveCoor(result.get(0), movedCoors, origCoors));
        double[] xs = new double[count];
        double[] ys = new double[count];
        for (int i = 0; i < count; i++) {
            LatLon ll = getEffectiveCoor(result.get(i), movedCoors, origCoors);
            xs[i] = proj.toX(ll);
            ys[i] = proj.toY(ll);
        }

        double mergeThrSq = mergeThreshold * mergeThreshold;
        boolean changed;
        do {
            changed = false;
            int i = 1;
            while (i < count && count > minSize) {
                if ((i & 0x3FF) == 0 && checkCancelled != null && checkCancelled.getAsBoolean()) {
                    return null;
                }
                double dx = xs[i - 1] - xs[i];
                double dy = ys[i - 1] - ys[i];
                if (dx * dx + dy * dy >= mergeThrSq) {
                    i++;
                    continue;
                }

                Node pNode = result.get(i - 1);
                Node cNode = result.get(i);
                boolean pAnchor = protectedNodes.contains(pNode);
                boolean cAnchor = protectedNodes.contains(cNode);
                if (pAnchor && cAnchor) {
                    i++;
                    continue;
                }

                boolean keepP;
                if (pAnchor) {
                    keepP = true;
                } else if (cAnchor) {
                    keepP = false;
                } else if (!isClosed && (i == 1 || i == count - 1)) {
                    keepP = (i == 1);
                } else if (priorityEnabled && pNode.getId() > 0 && cNode.getId() <= 0) {
                    keepP = true;
                } else if (priorityEnabled && cNode.getId() > 0 && pNode.getId() <= 0) {
                    keepP = false;
                } else {
                    double devP = calculateDeviationXY(xs, ys, count, i - 1, isClosed);
                    double devC = calculateDeviationXY(xs, ys, count, i, isClosed);
                    keepP = devP >= devC;
                }

                Node kept = keepP ? pNode : cNode;
                Node removed = keepP ? cNode : pNode;
                int keptIdx = keepP ? (i - 1) : i;
                int remIdx = keepP ? i : (i - 1);

                boolean moveKeptToRemoved = false;
                if (priorityEnabled && kept.getId() > 0 && removed.getId() <= 0) {
                    double devKept = calculateDeviationXY(xs, ys, count, keptIdx, isClosed);
                    double devRem = calculateDeviationXY(xs, ys, count, remIdx, isClosed);
                    if (devRem > devKept + 1e-4) {
                        moveKeptToRemoved = true;
                    }
                }

                if (mergeWouldIntersect(xs, ys, count, isClosed, i, keepP, moveKeptToRemoved)) {
                    i++;
                    continue;
                }

                double newX = moveKeptToRemoved ? xs[remIdx] : xs[keptIdx];
                double newY = moveKeptToRemoved ? ys[remIdx] : ys[keptIdx];
                if (moveKeptToRemoved) {
                    movedCoors.put(kept, getEffectiveCoor(removed, movedCoors, origCoors));
                    for (int k = 0; k < count; k++) {
                        if (result.get(k) == kept) {
                            xs[k] = newX;
                            ys[k] = newY;
                        }
                    }
                }

                int delIdx;
                if (isClosed && (i == count - 1 || i == 1)) {
                    if (i == count - 1) {
                        if (keepP) {
                            result.set(0, pNode);
                            xs[0] = newX;
                            ys[0] = newY;
                            xs[count - 2] = newX;
                            ys[count - 2] = newY;
                            delIdx = count - 1;
                        } else {
                            result.set(count - 1, cNode);
                            xs[count - 1] = newX;
                            ys[count - 1] = newY;
                            xs[0] = newX;
                            ys[0] = newY;
                            delIdx = count - 2;
                        }
                    } else {
                        if (keepP) {
                            xs[0] = newX;
                            ys[0] = newY;
                            xs[count - 1] = newX;
                            ys[count - 1] = newY;
                            delIdx = 1;
                        } else {
                            result.set(count - 1, cNode);
                            xs[count - 1] = newX;
                            ys[count - 1] = newY;
                            xs[i] = newX;
                            ys[i] = newY;
                            delIdx = 0;
                        }
                    }
                } else {
                    xs[keptIdx] = newX;
                    ys[keptIdx] = newY;
                    delIdx = remIdx;
                }

                result.remove(delIdx);
                System.arraycopy(xs, delIdx + 1, xs, delIdx, count - delIdx - 1);
                System.arraycopy(ys, delIdx + 1, ys, delIdx, count - delIdx - 1);
                count--;

                changed = true;
                i = Math.max(1, i - 1);
            }
        } while (changed && count > minSize);

        if (isClosed && result.size() >= 3) {
            Node first = result.get(0);
            if (result.get(result.size() - 1) != first) {
                result.set(result.size() - 1, first);
            }
        }
        return result;
    }

    private static boolean mergeWouldIntersect(
            double[] xs, double[] ys, int count, boolean isClosed,
            int i, boolean keepP, boolean moveKeptToRemoved) {

        int segAnchorIdx, farIdx;
        if (!moveKeptToRemoved) {
            if (keepP) {
                segAnchorIdx = i - 1;
                if (i == count - 1) {
                    if (!isClosed) return false;
                    farIdx = 1;
                } else {
                    farIdx = i + 1;
                }
            } else {
                segAnchorIdx = i;
                if (i == 1) {
                    if (!isClosed) return false;
                    farIdx = count - 2;
                } else {
                    farIdx = i - 2;
                }
            }
        } else {
            if (keepP) {
                segAnchorIdx = i;
                if (i == 1) {
                    if (!isClosed) return false;
                    farIdx = count - 2;
                } else {
                    farIdx = i - 2;
                }
            } else {
                segAnchorIdx = i - 1;
                if (i == count - 1) {
                    if (!isClosed) return false;
                    farIdx = 1;
                } else {
                    farIdx = i + 1;
                }
            }
        }

        double ax = xs[segAnchorIdx], ay = ys[segAnchorIdx];
        double bx = xs[farIdx], by = ys[farIdx];
        double aMinX = Math.min(ax, bx), aMaxX = Math.max(ax, bx);
        double aMinY = Math.min(ay, by), aMaxY = Math.max(ay, by);

        int ig1 = i - 1;
        int ig2 = i;
        int ig3 = farIdx;
        int lastSeg = count - 2;

        for (int s = 0; s <= lastSeg; s++) {
            int s2 = s + 1;
            if (matchesIgnored(s, ig1, ig2, ig3, isClosed, count) ||
                matchesIgnored(s2, ig1, ig2, ig3, isClosed, count)) {
                continue;
            }
            double cx = xs[s], cy = ys[s];
            double dx = xs[s2], dy = ys[s2];
            if (Math.max(cx, dx) < aMinX || Math.min(cx, dx) > aMaxX ||
                Math.max(cy, dy) < aMinY || Math.min(cy, dy) > aMaxY) {
                continue;
            }
            if (segmentsIntersect(ax, ay, bx, by, cx, cy, dx, dy)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesIgnored(int idx, int ig1, int ig2, int ig3, boolean isClosed, int count) {
        if (idx == ig1 || idx == ig2 || idx == ig3) return true;
        if (isClosed) {
            int last = count - 1;
            if (idx == 0) return ig1 == last || ig2 == last || ig3 == last;
            if (idx == last) return ig1 == 0 || ig2 == 0 || ig3 == 0;
        }
        return false;
    }

    private static LatLon getEffectiveCoor(Node node, Map<Node, LatLon> movedCoors, Map<Node, LatLon> origCoors) {
        if (movedCoors != null) {
            LatLon moved = movedCoors.get(node);
            if (moved != null) return moved;
        }
        return origCoors.get(node);
    }

    private static double calculateDeviationXY(double[] xs, double[] ys, int count, int idx, boolean isClosed) {
        if (count < 3) return 0.0;
        int pIdx, cIdx, nIdx;
        if (isClosed) {
            int ringSize = count - 1;
            cIdx = idx % ringSize;
            pIdx = (cIdx - 1 + ringSize) % ringSize;
            nIdx = (cIdx + 1) % ringSize;
        } else {
            if (idx <= 0 || idx >= count - 1) return 0.0;
            cIdx = idx;
            pIdx = idx - 1;
            nIdx = idx + 1;
        }
        double angle = calculateAngleRaw(xs[pIdx], ys[pIdx], xs[cIdx], ys[cIdx], xs[nIdx], ys[nIdx]);
        return Math.abs(180.0 - angle);
    }

    private static boolean segmentsIntersect(double a1x, double a1y, double a2x, double a2y, double b1x, double b1y, double b2x, double b2y) {
        double o1 = orientation(a1x, a1y, a2x, a2y, b1x, b1y);
        double o2 = orientation(a1x, a1y, a2x, a2y, b2x, b2y);
        double o3 = orientation(b1x, b1y, b2x, b2y, a1x, a1y);
        double o4 = orientation(b1x, b1y, b2x, b2y, a2x, a2y);

        if (((o1 > 0 && o2 < 0) || (o1 < 0 && o2 > 0)) &&
            ((o3 > 0 && o4 < 0) || (o3 < 0 && o4 > 0))) {
            return true;
        }

        if (o1 == 0 && onSegment(a1x, a1y, b1x, b1y, a2x, a2y)) return true;
        if (o2 == 0 && onSegment(a1x, a1y, b2x, b2y, a2x, a2y)) return true;
        if (o3 == 0 && onSegment(b1x, b1y, a1x, a1y, b2x, b2y)) return true;
        if (o4 == 0 && onSegment(b1x, b1y, a2x, a2y, b2x, b2y)) return true;

        return false;
    }

    private static double orientation(double px, double py, double qx, double qy, double rx, double ry) {
        double val = (qx - px) * (ry - py) - (qy - py) * (rx - px);
        double eps = 1e-11;
        return (val > eps) ? 1 : (val < -eps ? -1 : 0);
    }

    private static boolean onSegment(double px, double py, double qx, double qy, double rx, double ry) {
        return qx <= Math.max(px, rx) + 1e-11 && qx >= Math.min(px, rx) - 1e-11 &&
               qy <= Math.max(py, ry) + 1e-11 && qy >= Math.min(py, ry) - 1e-11;
    }

    private static double calculateAngleRaw(double x1, double y1, double x2, double y2, double x3, double y3) {
        double a2 = (x2 - x1) * (x2 - x1) + (y2 - y1) * (y2 - y1);
        double b2 = (x2 - x3) * (x2 - x3) + (y2 - y3) * (y2 - y3);
        double c2 = (x3 - x1) * (x3 - x1) + (y3 - y1) * (y3 - y1);
        if (a2 < 1e-18 || b2 < 1e-18) return 180.0;
        double cos = (a2 + b2 - c2) / (2.0 * Math.sqrt(a2 * b2));
        return Math.acos(Math.max(-1.0, Math.min(1.0, cos))) * 180.0 / Math.PI;
    }

    private void setupAutoClamp(JSpinner spinner, double min, Double max) {
        JSpinner.DefaultEditor editor = (JSpinner.DefaultEditor) spinner.getEditor();
        JFormattedTextField field = editor.getTextField();
        javax.swing.Timer timer = new javax.swing.Timer(1000, e -> {
            if (!field.isFocusOwner()) {
                return;
            }
            try {
                String text = field.getText().trim().replace(',', '.');
                if (!text.isEmpty()) {
                    double dVal = Double.parseDouble(text);
                    if (!Double.isFinite(dVal)) {
                        try { spinner.commitEdit(); } catch (Exception ignored) {}
                        return;
                    }
                    if (dVal < min) {
                        spinner.setValue(min);
                    } else if (max != null && dVal > max) {
                        spinner.setValue(max);
                    } else {
                        spinner.setValue(dVal);
                    }
                }
            } catch (Exception ex) {
                try { spinner.commitEdit(); } catch (Exception ignored) {}
            }
        });
        timer.setRepeats(false);
        field.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            private void trigger() {
                if (field.isFocusOwner()) {
                    timer.restart();
                }
            }
            @Override public void insertUpdate(javax.swing.event.DocumentEvent e) { trigger(); }
            @Override public void removeUpdate(javax.swing.event.DocumentEvent e) { trigger(); }
            @Override public void changedUpdate(javax.swing.event.DocumentEvent e) { trigger(); }
        });
    }
}