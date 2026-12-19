package dev.hexie.renderer.parse;

import dev.hexie.renderer.StructureRevision.Cell;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.parse.CompiledMesh.Tri;
import dev.hexie.renderer.parse.CompiledMesh.Vertex;
import dev.hexie.renderer.parse.PlaneFrame.UV;
import java.util.*;

/**
 * Exact surface-aware single-layer & zero-thickness opening cutter + parametric window generator.
 *
 * Rules:
 * - Works on both flat blocks AND curved/sloped OBJ carriage shells via per-point surface depth fields wEntry(u,v)/wExit(u,v).
 * - Thick shell: cuts entry layer + exit layer, hollows interior, clips internal seams inside [wEntry, wExit],
 *   bridges cavity walls following the actual surface curve, and NEVER cuts deeper walls behind wExit.
 * - Zero-thickness shell: single cut (一刀), no cavity walls.
 * - Frame & glass are clipped strictly to actually-cut surface polygons — nothing is ever stuffed into empty air.
 */
public final class CoplanarLayerCutter {
    private static final double THICKNESS_EPS = 4e-3;
    private static final double LAYER_GAP_EPS = 2e-2;
    private static final double NORMAL_DOT_MIN = 0.25;
    private static final double CLIP_EPS = 1e-8;
    // Only cut geometry on the aimed block/surface plane (never bridge across open air to a distant wall in the same section!)
    private static final double PLANE_ENTRY_MIN_W = -0.85;
    private static final double PLANE_ENTRY_MAX_W = 1.05;
    private static final double MAX_LAYER_THICKNESS = 1.35;

    public record CutResult(
            CompiledMesh cutHost,
            CompiledMesh windowFrame,
            CompiledMesh windowGlass,
            double wEntry,
            double wExit,
            boolean zeroThickness,
            boolean modified,
            int cutEntryTriangles,
            int cutExitTriangles
    ) {}

    private CoplanarLayerCutter() {}

    public static CutResult cutAndBuildWindow(CompiledMesh hostMesh, PlaneFrame frame, ParametricWindowSpec spec) {
        return cutAndBuildWindow(hostMesh, frame, spec, ParametricWindowSpec.DEFAULT_CORNER_SEGMENTS);
    }

    public static CutResult cutAndBuildWindow(CompiledMesh hostMesh, PlaneFrame frame, ParametricWindowSpec spec,
                                              int cornerSegments) {
        Objects.requireNonNull(hostMesh);
        Objects.requireNonNull(frame);
        Objects.requireNonNull(spec);
        List<UV> outerLoop = ensureCcw(dedupUv(spec.outerLoop(cornerSegments)));
        return cut(hostMesh, frame, outerLoop, spec, cornerSegments);
    }

    public static CutResult cutOpeningOnly(CompiledMesh hostMesh, PlaneFrame frame, List<UV> convexOuterLoop) {
        return cut(hostMesh, frame, ensureCcw(dedupUv(convexOuterLoop)), null, 0);
    }

    private record ProjectedCap(UV a, UV b, UV c, double da, double db, double dc, double det,
                                UV clipMid, double clipDepth, boolean translucent) {
        boolean covers(UV p) {
            double s = Math.signum(det);
            return cross2D(a, b, p) * s >= -1e-6 && cross2D(b, c, p) * s >= -1e-6 && cross2D(c, a, p) * s >= -1e-6;
        }
        double depthAt(UV p) {
            return da + cross2D(a, p, c) / det * (db - da) + cross2D(a, b, p) / det * (dc - da);
        }
        UV centroid() {
            return clipMid;
        }
        double nearestVertexDepth(UV p) {
            double d0 = distSq(p, a), d1 = distSq(p, b), d2 = distSq(p, c);
            if (d0 <= d1 && d0 <= d2) return da;
            return d1 <= d2 ? db : dc;
        }
        double minVertexDistSq(UV p) {
            return Math.min(distSq(p, a), Math.min(distSq(p, b), distSq(p, c)));
        }
    }

    private record DepthField(
            List<ProjectedCap> entryCaps,
            List<ProjectedCap> exitCaps,
            double minEntry,
            double fallbackExit,
            boolean zeroThickness,
            double maxEntry,
            double maxExit
    ) {
        double entryDepthAt(UV p) {
            double best = Double.POSITIVE_INFINITY;
            for (var c : entryCaps) {
                if (c.covers(p)) {
                    double d = c.depthAt(p);
                    if (d < best) best = d;
                }
            }
            if (Double.isFinite(best)) return best;
            double bestDist = Double.POSITIVE_INFINITY;
            double bestD = minEntry;
            for (var c : entryCaps) {
                double dist = Math.min(distSq(p, c.centroid()), c.minVertexDistSq(p));
                if (dist < bestDist) {
                    bestDist = dist;
                    bestD = c.nearestVertexDepth(p);
                }
            }
            return bestD;
        }

        double exitDepthAt(UV p, double wIn) {
            if (zeroThickness) return wIn;
            double maxAllowed = wIn + MAX_LAYER_THICKNESS;
            double best = Double.POSITIVE_INFINITY;
            for (var c : exitCaps) {
                if (c.covers(p)) {
                    double d = c.depthAt(p);
                    if (d > wIn + THICKNESS_EPS && d <= maxAllowed && d < best) best = d;
                }
            }
            if (Double.isFinite(best)) return best;
            double bestDist = Double.POSITIVE_INFINITY;
            double clampedFallback = Math.min(maxAllowed, Math.max(wIn + THICKNESS_EPS, fallbackExit));
            double bestD = clampedFallback;
            for (var c : exitCaps) {
                double cand = c.nearestVertexDepth(p);
                if (cand <= wIn + THICKNESS_EPS || cand > maxAllowed) continue;
                double dist = Math.min(distSq(p, c.centroid()), c.minVertexDistSq(p));
                if (dist < bestDist) {
                    bestDist = dist;
                    bestD = cand;
                }
            }
            return bestD;
        }

        boolean hasOpaqueEntryAt(UV p, double depth) {
            for (var c : entryCaps) {
                if (!c.translucent && c.covers(p) && Math.abs(c.depthAt(p) - depth) <= LAYER_GAP_EPS) {
                    return true;
                }
            }
            return false;
        }

        boolean isFirstLayerEntry(UV mid, double triDepth) {
            if (triDepth < minEntry - LAYER_GAP_EPS || triDepth > maxEntry + LAYER_GAP_EPS) return false;
            for (var ex : exitCaps) {
                if (ex.covers(mid) && ex.depthAt(mid) < triDepth - THICKNESS_EPS) return false;
            }
            return true;
        }

        boolean isFirstLayerExit(UV mid, double triDepth) {
            if (zeroThickness) return Math.abs(triDepth - entryDepthAt(mid)) <= THICKNESS_EPS;
            double wIn = entryDepthAt(mid);
            if (triDepth <= wIn + THICKNESS_EPS) return false;
            for (var ex : exitCaps) {
                if (ex.covers(mid)) {
                    double exD = ex.depthAt(mid);
                    if (exD > wIn + THICKNESS_EPS && exD < triDepth - LAYER_GAP_EPS) return false;
                }
            }
            return triDepth <= maxExit + LAYER_GAP_EPS;
        }
    }

    /**
     * The extended clipping lines of a rounded window must not subdivide a distant panel.
     * Reject only if all three vertices are strictly beyond the same enclosing plane.
     * Rounded corners leave at least 2e-4 of straight edge on each side. CLIP_EPS is
     * measured in cross-product units, so leave a margin larger than CLIP_EPS / 2e-4.
     */
    private static PlaneFrame.Footprint bounds(PlaneFrame frame, ParametricWindowSpec spec) {
        double pad = 2 * CLIP_EPS / 2e-4;
        return new PlaneFrame.Footprint(frame,
                spec.offsetU() - spec.width() * .5 - pad, spec.offsetU() + spec.width() * .5 + pad,
                spec.offsetV() - spec.height() * .5 - pad, spec.offsetV() + spec.height() * .5 + pad);
    }

    /**
     * A train may have dozens of consecutive cuts in the same mesh. Keep triangles in source
     * order and process only the spans touched by each opening. Never regroup on material:
     * equal-depth caps, interpolation and subsequent sticker projections depend on that order.
     */
    static final class WindowBatch {
        private static final int SPAN = 32;

        private static final class Page {
            final List<Tri> faces;
            final dev.hexie.renderer.Bounds bounds;
            int inputEnd, outputEnd;

            Page(List<Tri> faces) {
                this.faces = List.copyOf(faces);
                bounds = CompiledMesh.boundsOf(faces);
            }
        }

        private final CompiledMesh original;
        private final ArrayList<Page> selected = new ArrayList<>();
        private final ArrayList<Tri> active = new ArrayList<>();
        private List<Page> pages = new ArrayList<>();
        private int size, cursor;
        private boolean changed;

        WindowBatch(CompiledMesh source) {
            original = source;
            size = source.triangles().size();
            append(pages, source.triangles(), 0, size);
        }

        private static void append(List<Page> dest, List<Tri> faces, int start, int end) {
            while (start < end) {
                int next = Math.min(start + SPAN, end);
                dest.add(new Page(faces.subList(start, next)));
                start = next;
            }
        }

        // This scratch list is consumed immediately, before the next cut or decal.
        List<Tri> candidates(PlaneFrame.Footprint bounds) {
            active.clear();
            selected.clear();
            cursor = 0;
            for (Page page : pages) {
                if (bounds.disjoint(page.bounds)) continue;
                page.inputEnd = active.size() + page.faces.size();
                selected.add(page);
                active.addAll(page.faces);
            }
            return active;
        }

        void add(PlaneFrame frame, ParametricWindowSpec spec, List<CompiledMesh> overlays) {
            if (candidates(bounds(frame, spec)).isEmpty()) return;
            int segments = ParametricWindowSpec.DEFAULT_CORNER_SEGMENTS;
            var loop = ensureCcw(dedupUv(spec.outerLoop(segments)));
            CutFaces result = cutFaces(active, frame, loop, spec, segments, this);
            if (!result.modified()) return;
            changed = true;
            if (!result.windowFrame().isEmpty()) overlays.add(result.windowFrame());
            if (!result.windowGlass().isEmpty()) overlays.add(result.windowGlass());
            List<Tri> faces = result.host();
            var next = new ArrayList<Page>(pages.size() + 2);
            int start = 0;
            cursor = 0;
            for (Page page : pages) {
                if (cursor < selected.size() && selected.get(cursor) == page) {
                    append(next, faces, start, page.outputEnd);
                    start = page.outputEnd;
                    cursor++;
                } else {
                    next.add(page);
                }
            }
            // Cavity walls are emitted after all original triangles.
            append(next, faces, start, faces.size());
            size += faces.size() - active.size();
            pages = next;
        }

        private void boundary(int input, int output) {
            if (selected.get(cursor).inputEnd == input) selected.get(cursor++).outputEnd = output;
        }

        CompiledMesh finish() {
            if (!changed) return original;
            var out = new ArrayList<Tri>(size);
            for (Page p : pages) out.addAll(p.faces);
            return CompiledMesh.of(out);
        }
    }

    private record CutSegment(PolyVert p0, PolyVert p1, String materialId, int argb, Cell sourceCell) {}

    // Test ownership before collecting depth samples AND before clipping (including perpendicular faces).
    // Single-block chunk meshes have already been filtered at their block position.
    private static boolean outsideWindow(Tri t, PlaneFrame.Footprint bounds) {
        if (bounds == null) return false;
        Cell cell = t.sourceCell();
        return (cell != null && !bounds.frame().inAnchorLayer(cell.x(), cell.y(), cell.z())) || bounds.disjoint(t);
    }

    private static CutResult cut(CompiledMesh hostMesh, PlaneFrame frame, List<UV> outerLoop,
                                 ParametricWindowSpec windowSpec, int cornerSegments) {
        var result = cutFaces(hostMesh.triangles(), frame, outerLoop, windowSpec, cornerSegments, null);
        return new CutResult(result.modified() ? CompiledMesh.of(result.host()) : hostMesh,
                result.windowFrame(), result.windowGlass(), result.wEntry(), result.wExit(),
                result.zeroThickness(), result.modified(), result.cutEntryTriangles(), result.cutExitTriangles());
    }

    // Each window edits only a few pages. Build the host submesh ranges once when the
    // batch finishes. Never publish the scratch list or use it beyond the current cut.
    private record CutFaces(List<Tri> host, CompiledMesh windowFrame, CompiledMesh windowGlass,
                            double wEntry, double wExit, boolean zeroThickness, boolean modified,
                            int cutEntryTriangles, int cutExitTriangles) {
        static CutFaces unchanged(List<Tri> host, double entry, double exit, boolean thin) {
            return new CutFaces(host, CompiledMesh.EMPTY, CompiledMesh.EMPTY, entry, exit, thin, false, 0, 0);
        }
    }

    private static CutFaces cutFaces(List<Tri> tris, PlaneFrame frame, List<UV> outerLoop,
                                     ParametricWindowSpec windowSpec, int cornerSegments, WindowBatch batch) {
        if (tris.isEmpty() || outerLoop.size() < 3) {
            return CutFaces.unchanged(tris, 0, 0, true);
        }

        var bounds = windowSpec == null ? null : bounds(frame, windowSpec);
        var overlap = new Overlap();
        var rawEntries = new ArrayList<ProjectedCap>();
        var rawExits = new ArrayList<ProjectedCap>();
        double minEntry = Double.POSITIVE_INFINITY;

        BitSet nearby = bounds != null && tris.size() >= 128 ? new BitSet(tris.size()) : null;
        for (int i = 0; i < tris.size(); i++) {
            Tri t = tris.get(i);
            if (outsideWindow(t, bounds)) continue;
            if (nearby != null) nearby.set(i);
            Vec n = t.geometricNormal();
            double nw = n.dot(frame.w());
            if (Math.abs(nw) < NORMAL_DOT_MIN) continue;
            double da = frame.depth(t.a().pos()), db = frame.depth(t.b().pos()), dc = frame.depth(t.c().pos());
            double dMin = Math.min(da, Math.min(db, dc));
            double dMax = Math.max(da, Math.max(db, dc));
            // Ignore distant walls in the same section/contraption that do not sit on this window's surface plane!
            if (dMax < PLANE_ENTRY_MIN_W || dMin > PLANE_ENTRY_MAX_W + MAX_LAYER_THICKNESS) continue;
            UV a = frame.project(t.a().pos()), b = frame.project(t.b().pos()), c = frame.project(t.c().pos());
            double det = cross2D(a, b, c);
            if (Math.abs(det) <= 1e-11) continue;
            UV clipMid = overlap.centroid(a, b, c, outerLoop);
            if (clipMid == null) continue;
            double clipDepth = da + cross2D(a, clipMid, c) / det * (db - da) + cross2D(a, b, clipMid) / det * (dc - da);
            if (clipDepth < PLANE_ENTRY_MIN_W || clipDepth > PLANE_ENTRY_MAX_W + MAX_LAYER_THICKNESS) continue;
            var cap = new ProjectedCap(a, b, c, da, db, dc, det, clipMid, clipDepth, t.translucent());
            if (nw < -NORMAL_DOT_MIN) {
                if (clipDepth <= PLANE_ENTRY_MAX_W) {
                    rawEntries.add(cap);
                    minEntry = Math.min(minEntry, Math.min(clipDepth, Math.min(da, Math.min(db, dc))));
                }
            } else {
                rawExits.add(cap);
            }
        }

        if (rawEntries.isEmpty()) {
            return CutFaces.unchanged(tris, 0, 0, true);
        }

        // 1. Isolate frontmost-layer entry caps (evaluating at in-window clipMid so large panels never misclassify!)
        var firstEntries = new ArrayList<ProjectedCap>(rawEntries.size());
        double maxEntry = minEntry;
        for (var en : rawEntries) {
            UV mid = en.clipMid();
            double enD = en.clipDepth();
            boolean behindExit = false;
            for (var ex : rawExits) {
                if (ex.covers(mid) && ex.depthAt(mid) < enD - THICKNESS_EPS) {
                    behindExit = true;
                    break;
                }
            }
            if (!behindExit) {
                firstEntries.add(en);
                maxEntry = Math.max(maxEntry, Math.max(enD, Math.max(en.da, Math.max(en.db, en.dc))));
            }
        }
        if (firstEntries.isEmpty()) firstEntries.addAll(rawEntries);

        // 2. Isolate first-layer exit caps directly behind first-layer entry caps (always tested at in-window clipMid!)
        var firstExits = new ArrayList<ProjectedCap>(rawExits.size());
        double minExit = Double.POSITIVE_INFINITY;
        double maxExit = Double.NEGATIVE_INFINITY;
        for (var ex : rawExits) {
            UV mid = ex.clipMid();
            double exD = ex.clipDepth();
            double frontEnD = Double.POSITIVE_INFINITY;
            for (var en : firstEntries) {
                if (en.covers(mid)) {
                    double d = en.depthAt(mid);
                    if (d < exD - THICKNESS_EPS && d < frontEnD) frontEnD = d;
                }
            }
            if (!Double.isFinite(frontEnD) || exD - frontEnD > MAX_LAYER_THICKNESS) continue;
            boolean behindEarlierExit = false;
            for (var otherEx : rawExits) {
                if (otherEx == ex) continue;
                if (otherEx.covers(mid)) {
                    double oD = otherEx.depthAt(mid);
                    if (oD > frontEnD + THICKNESS_EPS && oD < exD - LAYER_GAP_EPS) {
                        behindEarlierExit = true;
                        break;
                    }
                }
            }
            if (!behindEarlierExit) {
                firstExits.add(ex);
                minExit = Math.min(minExit, exD);
                maxExit = Math.max(maxExit, Math.max(exD, Math.max(ex.da, Math.max(ex.db, ex.dc))));
            }
        }
        if (firstExits.isEmpty()) {
            for (var ex : rawExits) {
                double exD = ex.clipDepth();
                if (exD > minEntry + THICKNESS_EPS && exD <= maxEntry + MAX_LAYER_THICKNESS
                        && (!Double.isFinite(minExit) || exD < minExit + LAYER_GAP_EPS)) {
                    firstExits.add(ex);
                    minExit = Math.min(minExit, exD);
                    maxExit = Math.max(maxExit, Math.max(exD, Math.max(ex.da, Math.max(ex.db, ex.dc))));
                }
            }
        }

        boolean zeroThickness = !Double.isFinite(minExit) || (minExit - minEntry <= THICKNESS_EPS);
        double wExit = zeroThickness ? minEntry : minExit;
        if (!Double.isFinite(maxExit)) maxExit = wExit;
        if (zeroThickness) {
            firstExits.clear();
            for (var ex : rawExits) {
                double exD = ex.clipDepth();
                if (Math.abs(exD - minEntry) <= THICKNESS_EPS) firstExits.add(ex);
            }
        }

        DepthField field = new DepthField(firstEntries, firstExits, minEntry, wExit, zeroThickness, maxEntry, maxExit);

        // Prepare innerLoop for surface-clipped parametric frame & glass
        List<UV> innerLoop = null;
        double thick = 0.0;
        if (windowSpec != null) {
            int segs = Math.max(1, cornerSegments);
            double hw = windowSpec.width() * 0.5, hh = windowSpec.height() * 0.5;
            double rOut = Math.max(0.0, windowSpec.effectiveCornerRadius());
            thick = Math.max(0.0, windowSpec.effectiveFrameThickness());
            double ihw = Math.max(0.0, hw - thick), ihh = Math.max(0.0, hh - thick);
            double rIn = Math.max(0.0, Math.min(rOut - thick, Math.min(ihw, ihh)));
            int steps = rOut > 1e-6 ? segs : 1;
            if (ihw > 1e-4 && ihh > 1e-4) {
                innerLoop = ensureCcw(dedupUv(samplePairedRoundedRect(windowSpec.offsetU(), windowSpec.offsetV(), ihw, ihh, rIn, steps)));
            }
        }

        boolean emitHostCavityWalls = !zeroThickness && (windowSpec == null || thick <= 1e-5);
        var outHostTris = new ArrayList<Tri>(tris.size() + 32);
        var frameTris = new ArrayList<Tri>();
        var glassTris = new ArrayList<Tri>();
        var boundaryWallSegments = new ArrayList<CutSegment>();
        int cutEntryCount = 0;
        int cutExitCount = 0;
        for (int i = 0; i < tris.size(); i++) {
            if (batch != null) batch.boundary(i, outHostTris.size());
            Tri t = tris.get(i);
            if (nearby != null ? !nearby.get(i) : outsideWindow(t, bounds)) {
                outHostTris.add(t);
                continue;
            }
            Vec n = t.geometricNormal();
            double nw = n.dot(frame.w());
            double da = frame.depth(t.a().pos()), db = frame.depth(t.b().pos()), dc = frame.depth(t.c().pos());
            if (Math.abs(nw) < NORMAL_DOT_MIN) {
                double minW = Math.min(da, Math.min(db, dc));
                double maxW = Math.max(da, Math.max(db, dc));
                double pad = zeroThickness ? 0.01 : 0.012;
                if (maxW <= minEntry - pad || minW >= maxExit + pad) {
                    outHostTris.add(t);
                    continue;
                }
                // Sloped/curved shell side caps & internal panel flanges live completely inside [minEntry, maxExit]:
                // clip the ENTIRE triangle outside the opening prism (never split at a lower centroid sample!).
                if (zeroThickness || maxW <= maxExit + 0.015) {
                    outHostTris.addAll(clipPerpendicularTriOutsidePrism(t, frame, outerLoop));
                    continue;
                }
                // Genuine deeper perpendicular wall extending past the shell's exit face: keep portion behind maxExit.
                var splitW = splitTriByMaxDepth(t, frame, maxExit + 0.008);
                outHostTris.addAll(splitW.deeper);
                for (Tri shallowTri : splitW.shallower) {
                    outHostTris.addAll(clipPerpendicularTriOutsidePrism(shallowTri, frame, outerLoop));
                }
                continue;
            }
            UV a = frame.project(t.a().pos()), b = frame.project(t.b().pos()), c = frame.project(t.c().pos());
            double det = cross2D(a, b, c);
            if (Math.abs(det) <= 1e-11) {
                outHostTris.add(t);
                continue;
            }
            UV overlapMid = overlap.centroid(a, b, c, outerLoop);
            if (overlapMid == null) {
                outHostTris.add(t);
                continue;
            }
            double d = da + cross2D(a, overlapMid, c) / det * (db - da) + cross2D(a, b, overlapMid) / det * (dc - da);
            boolean isEntry = nw < -NORMAL_DOT_MIN && field.isFirstLayerEntry(overlapMid, d);
            boolean isExit = nw > NORMAL_DOT_MIN && field.isFirstLayerExit(overlapMid, d);
            if (!isEntry && !isExit) {
                outHostTris.add(t);
                continue;
            }
            var clipped = subtractConvexFromTri(t, frame, outerLoop, isEntry && emitHostCavityWalls, boundaryWallSegments);
            outHostTris.addAll(clipped.outside);
            if (clipped.cut) {
                if (isEntry) {
                    cutEntryCount++;
                    boolean redundantTranslucent = t.translucent() && field.hasOpaqueEntryAt(overlapMid, d);
                    if (windowSpec != null && !redundantTranslucent && clipped.inside.size() >= 3) {
                        emitSurfaceClippedWindow(clipped.inside, n, frame, field, windowSpec, thick, innerLoop, frameTris, glassTris);
                    }
                }
                if (isExit) cutExitCount++;
            }
        }

        boolean modified = cutEntryCount > 0 || cutExitCount > 0;
        if (!modified) {
            return CutFaces.unchanged(tris, minEntry, wExit, zeroThickness);
        }

        // Bridge hole cavity walls strictly along actually-cut outerLoop edges (only when no solid frame covers them)
        if (batch != null) batch.boundary(tris.size(), outHostTris.size());
        int nextFaceId = (batch != null ? batch.size : tris.size()) + 1;
        if (emitHostCavityWalls && !boundaryWallSegments.isEmpty()) {
            for (var seg : boundaryWallSegments) {
                Vec p0Front = seg.p0.v().pos();
                Vec p1Front = seg.p1.v().pos();
                double w0f = frame.depth(p0Front), w1f = frame.depth(p1Front);
                double w0b = field.exitDepthAt(seg.p0.uv(), w0f), w1b = field.exitDepthAt(seg.p1.uv(), w1f);
                Vec p0Back = p0Front.plus(frame.w().times(w0b - w0f));
                Vec p1Back = p1Front.plus(frame.w().times(w1b - w1f));
                Vec edge = p1Front.minus(p0Front);
                Vec wallNormal = edge.cross(frame.w());
                double len = Math.sqrt(wallNormal.dot(wallNormal));
                if (len <= 1e-12) continue;
                wallNormal = wallNormal.times(1.0 / len);
                double u0 = seg.p0.v().u(), v0 = seg.p0.v().v();
                double u1 = seg.p1.v().u(), v1 = seg.p1.v().v();
                Vertex v0f = new Vertex(p0Front, wallNormal, u0, v0);
                Vertex v1f = new Vertex(p1Front, wallNormal, u1, v1);
                Vertex v1b = new Vertex(p1Back, wallNormal, u1, v1);
                Vertex v0b = new Vertex(p0Back, wallNormal, u0, v0);
                outHostTris.add(new Tri(nextFaceId++, v0f, v1f, v1b, seg.materialId, seg.argb, false, seg.sourceCell));
                outHostTris.add(new Tri(nextFaceId++, v0f, v1b, v0b, seg.materialId, seg.argb, false, seg.sourceCell));
            }
        }

        return new CutFaces(outHostTris, CompiledMesh.of(frameTris), CompiledMesh.of(glassTris),
                minEntry, wExit, zeroThickness, true, cutEntryCount, cutExitCount);
    }

    private static void emitSurfaceClippedWindow(List<PolyVert> cutPoly, Vec surfNormal, PlaneFrame frame,
                                                 DepthField field, ParametricWindowSpec spec, double thick,
                                                 List<UV> innerLoop, List<Tri> frameOut, List<Tri> glassOut) {
        Vec frontN = surfNormal;
        Vec backN = surfNormal.times(-1.0);
        int fArgb = spec.frameArgb();
        int gArgb = spec.glassArgb();

        if (innerLoop == null) {
            if (thick > 1e-5) emitFramePolyFrontBack(cutPoly, frame, field, frontN, backN, fArgb, frameOut);
            return;
        }

        var sp = new SplitPoly(cutPoly);
        int m = innerLoop.size();
        for (int k = 0; k < m; k++) {
            if (sp.in.size() < 3) break;
            UV e0 = innerLoop.get(k), e1 = innerLoop.get((k + 1) % m);
            sp.clip(e0, e1, false);
            if (thick > 1e-5 && sp.out.size() >= 3 && polygonArea2D(sp.out) > 1e-10) {
                emitFramePolyFrontBack(sp.out, frame, field, frontN, backN, fArgb, frameOut);
            }
        }
        var glassPoly = sp.in;
        if (glassPoly.size() < 3 || polygonArea2D(glassPoly) <= 1e-10) return;

        if (spec.hasGlass() && spec.glassAlpha() > 1e-4) {
            Vec[] mids = new Vec[glassPoly.size()];
            for (int i = 0; i < glassPoly.size(); i++) {
                PolyVert pv = glassPoly.get(i);
                Vec pf = pv.v().pos();
                double wIn = frame.depth(pf);
                double wOut = field.exitDepthAt(pv.uv(), wIn);
                mids[i] = field.zeroThickness ? pf : pf.plus(frame.w().times(0.5 * (wOut - wIn)));
            }
            int gid = glassOut.size();
            for (int i = 1; i + 1 < mids.length; i++) {
                gid = addTriIfValid(glassOut, gid, mids[0], mids[i], mids[i + 1], frontN, "hexie:window_glass", gArgb, true);
                gid = addTriIfValid(glassOut, gid, mids[0], mids[i + 1], mids[i], backN, "hexie:window_glass", gArgb, true);
            }
        }

        if (thick > 1e-5 && !field.zeroThickness) {
            int fid = frameOut.size();
            for (int i = 0; i < glassPoly.size(); i++) {
                PolyVert p0 = glassPoly.get(i), p1 = glassPoly.get((i + 1) % glassPoly.size());
                if (distSq(p0.uv(), p1.uv()) <= 1e-12) continue;
                PolyVert[] aligned = matchLoopEdge(p0, p1, innerLoop);
                if (aligned == null) continue;
                Vec p0fRaw = aligned[0].v().pos(), p1fRaw = aligned[1].v().pos();
                double w0f = frame.depth(p0fRaw), w1f = frame.depth(p1fRaw);
                double w0b = field.exitDepthAt(aligned[0].uv(), w0f), w1b = field.exitDepthAt(aligned[1].uv(), w1f);
                Vec p0f = p0fRaw.plus(frame.w().times(-0.002));
                Vec p1f = p1fRaw.plus(frame.w().times(-0.002));
                Vec p0b = p0fRaw.plus(frame.w().times(w0b - w0f + 0.002));
                Vec p1b = p1fRaw.plus(frame.w().times(w1b - w1f + 0.002));
                Vec edge = p1f.minus(p0f);
                Vec inN = edge.cross(frame.w());
                double len = Math.sqrt(inN.dot(inN));
                if (len > 1e-12) {
                    fid = addQuadIfValid(frameOut, fid, p0f, p1f, p1b, p0b, inN.times(1.0 / len), "hexie:window_frame", fArgb, false);
                }
            }
        }
    }

    private static void emitFramePolyFrontBack(List<PolyVert> poly, PlaneFrame frame, DepthField field,
                                               Vec frontN, Vec backN, int fArgb, List<Tri> frameOut) {
        int n = poly.size();
        Vec[] front = new Vec[n], back = new Vec[n];
        for (int i = 0; i < n; i++) {
            PolyVert pv = poly.get(i);
            Vec pf = pv.v().pos();
            double wIn = frame.depth(pf);
            double wOut = field.exitDepthAt(pv.uv(), wIn);
            front[i] = pf.plus(frame.w().times(-0.002));
            back[i] = pf.plus(frame.w().times(wOut - wIn + 0.002));
        }
        int fid = frameOut.size();
        for (int i = 1; i + 1 < n; i++) {
            fid = addTriIfValid(frameOut, fid, front[0], front[i], front[i + 1], frontN, "hexie:window_frame", fArgb, false);
            fid = addTriIfValid(frameOut, fid, back[0], back[i + 1], back[i], backN, "hexie:window_frame", fArgb, false);
        }
    }

    private record DepthSplit(List<Tri> shallower, List<Tri> deeper) {}

    private static DepthSplit splitTriByMaxDepth(Tri tri, PlaneFrame frame, double maxW) {
        double da = frame.depth(tri.a().pos()), db = frame.depth(tri.b().pos()), dc = frame.depth(tri.c().pos());
        if (da <= maxW && db <= maxW && dc <= maxW) return new DepthSplit(List.of(tri), List.of());
        if (da >= maxW && db >= maxW && dc >= maxW) return new DepthSplit(List.of(), List.of(tri));
        List<Vertex> poly = List.of(tri.a(), tri.b(), tri.c());
        double[] ds = {da, db, dc};
        var shallow = new ArrayList<Vertex>(4);
        var deep = new ArrayList<Vertex>(4);
        for (int i = 0; i < 3; i++) {
            int j = (i + 1) % 3;
            Vertex p = poly.get(i), q = poly.get(j);
            double dp = ds[i] - maxW, dq = ds[j] - maxW;
            if (dp <= CLIP_EPS) shallow.add(p);
            if (dp >= -CLIP_EPS) deep.add(p);
            if ((dp < -CLIP_EPS && dq > CLIP_EPS) || (dp > CLIP_EPS && dq < -CLIP_EPS)) {
                double t = dp / (dp - dq);
                Vec pos = p.pos().plus(q.pos().minus(p.pos()).times(t));
                Vertex mid = new Vertex(pos, p.normal(), p.u() + (q.u() - p.u()) * t, p.v() + (q.v() - p.v()) * t);
                shallow.add(mid);
                deep.add(mid);
            }
        }
        var sTris = new ArrayList<Tri>(2);
        var dTris = new ArrayList<Tri>(2);
        fanTriVerts(shallow, tri, sTris);
        fanTriVerts(deep, tri, dTris);
        return new DepthSplit(sTris, dTris);
    }

    private static void fanTriVerts(List<Vertex> poly, Tri src, List<Tri> out) {
        if (poly.size() < 3) return;
        Vertex v0 = poly.get(0);
        for (int i = 1; i + 1 < poly.size(); i++) {
            Tri t = new Tri(src.originalFaceId(), v0, poly.get(i), poly.get(i + 1),
                    src.materialId(), src.argb(), src.translucent(), src.sourceCell());
            if (t.area2() > 1e-11) out.add(t);
        }
    }

    public record WindowParts(CompiledMesh frame, CompiledMesh glass) {}

    /** Standalone parameterized window frame + glass builder (e.g. for preview meshes). */
    public static WindowParts buildParametricWindow(PlaneFrame frame, ParametricWindowSpec spec,
                                                    double wEntry, double wExit, boolean zeroThickness,
                                                    int cornerSegments) {
        int segs = Math.max(1, cornerSegments);
        double cx = spec.offsetU(), cy = spec.offsetV();
        double hw = spec.width() * 0.5, hh = spec.height() * 0.5;
        double rOut = Math.max(0.0, spec.effectiveCornerRadius());
        double thick = Math.max(0.0, spec.effectiveFrameThickness());
        double ihw = Math.max(0.0, hw - thick), ihh = Math.max(0.0, hh - thick);
        double rIn = Math.max(0.0, Math.min(rOut - thick, Math.min(ihw, ihh)));

        int stepsPerCorner = rOut > 1e-6 ? segs : 1;
        var outerPts = samplePairedRoundedRect(cx, cy, hw, hh, rOut, stepsPerCorner);
        var innerPts = ihw > 1e-4 && ihh > 1e-4
                ? samplePairedRoundedRect(cx, cy, ihw, ihh, rIn, stepsPerCorner)
                : null;

        var frameTris = new ArrayList<Tri>();
        var glassTris = new ArrayList<Tri>();
        int fid = 0;
        int fArgb = spec.frameArgb();
        Vec frontN = frame.outward();
        Vec backN = frame.w();

        if (thick > 1e-5) {
            if (innerPts == null) {
                Vec centerF = frame.unproject(cx, cy, wEntry);
                Vec centerB = frame.unproject(cx, cy, wExit);
                for (int i = 0; i < outerPts.size(); i++) {
                    UV a = outerPts.get(i), b = outerPts.get((i + 1) % outerPts.size());
                    fid = addTriIfValid(frameTris, fid, centerF, frame.unproject(a.u(), a.v(), wEntry),
                            frame.unproject(b.u(), b.v(), wEntry), frontN, "hexie:window_frame", fArgb, false);
                    fid = addTriIfValid(frameTris, fid, centerB, frame.unproject(b.u(), b.v(), wExit),
                            frame.unproject(a.u(), a.v(), wExit), backN, "hexie:window_frame", fArgb, false);
                }
            } else {
                int n = outerPts.size();
                for (int i = 0; i < n; i++) {
                    int j = (i + 1) % n;
                    UV o0 = outerPts.get(i), o1 = outerPts.get(j);
                    UV i0 = innerPts.get(i), i1 = innerPts.get(j);
                    Vec o0f = frame.unproject(o0.u(), o0.v(), wEntry);
                    Vec o1f = frame.unproject(o1.u(), o1.v(), wEntry);
                    Vec i1f = frame.unproject(i1.u(), i1.v(), wEntry);
                    Vec i0f = frame.unproject(i0.u(), i0.v(), wEntry);
                    fid = addQuadIfValid(frameTris, fid, o0f, o1f, i1f, i0f, frontN, "hexie:window_frame", fArgb, false);

                    Vec o0b = frame.unproject(o0.u(), o0.v(), wExit);
                    Vec o1b = frame.unproject(o1.u(), o1.v(), wExit);
                    Vec i1b = frame.unproject(i1.u(), i1.v(), wExit);
                    Vec i0b = frame.unproject(i0.u(), i0.v(), wExit);
                    fid = addQuadIfValid(frameTris, fid, o0b, i0b, i1b, o1b, backN, "hexie:window_frame", fArgb, false);

                    if (!zeroThickness) {
                        Vec edgeIn = i1f.minus(i0f);
                        Vec inN = edgeIn.cross(frame.w());
                        double inLen = Math.sqrt(inN.dot(inN));
                        if (inLen > 1e-12) {
                            fid = addQuadIfValid(frameTris, fid, i0f, i1f, i1b, i0b, inN.times(1.0 / inLen), "hexie:window_frame", fArgb, false);
                        }
                    }
                }
            }
        }

        if (spec.hasGlass() && spec.glassAlpha() > 1e-4) {
            List<UV> glassLoop = innerPts != null ? innerPts : outerPts;
            double wGlass = zeroThickness ? wEntry : (wEntry + wExit) * 0.5;
            Vec cPos = frame.unproject(cx, cy, wGlass);
            int gArgb = spec.glassArgb();
            int gid = 0;
            for (int i = 0; i < glassLoop.size(); i++) {
                UV a = glassLoop.get(i), b = glassLoop.get((i + 1) % glassLoop.size());
                Vec pa = frame.unproject(a.u(), a.v(), wGlass);
                Vec pb = frame.unproject(b.u(), b.v(), wGlass);
                gid = addTriIfValid(glassTris, gid, cPos, pa, pb, frontN, "hexie:window_glass", gArgb, true);
                gid = addTriIfValid(glassTris, gid, cPos, pb, pa, backN, "hexie:window_glass", gArgb, true);
            }
        }

        return new WindowParts(CompiledMesh.of(frameTris), CompiledMesh.of(glassTris));
    }

    public static CompiledMesh buildPreviewMesh(PlaneFrame frame, ParametricWindowSpec spec, double depthThickness) {
        boolean zero = depthThickness <= THICKNESS_EPS;
        var parts = buildParametricWindow(frame, spec, 0.0, zero ? 0.0 : depthThickness, zero,
                ParametricWindowSpec.DEFAULT_CORNER_SEGMENTS);
        return CompiledMesh.merge(List.of(parts.frame, parts.glass));
    }

    private static List<UV> samplePairedRoundedRect(double cx, double cy, double hw, double hh, double r, int stepsPerCorner) {
        double cr = Math.max(0.0, Math.min(r, Math.min(hw, hh)));
        var pts = new ArrayList<UV>(4 * (stepsPerCorner + 1));
        double[] ccx = {cx + hw - cr, cx + hw - cr, cx - hw + cr, cx - hw + cr};
        double[] ccy = {cy - hh + cr, cy + hh - cr, cy + hh - cr, cy - hh + cr};
        double[] startAngle = {-Math.PI * 0.5, 0.0, Math.PI * 0.5, Math.PI};
        for (int c = 0; c < 4; c++) {
            for (int i = 0; i <= stepsPerCorner; i++) {
                double ang = startAngle[c] + (Math.PI * 0.5) * i / stepsPerCorner;
                pts.add(new UV(ccx[c] + Math.cos(ang) * cr, ccy[c] + Math.sin(ang) * cr));
            }
        }
        return pts;
    }

    private record ClipOut(List<Tri> outside, List<PolyVert> inside, boolean cut) {}

    private record PolyVert(Vertex v, UV uv) {
        private static Vec between(Vec a, Vec b, double t) {
            return new Vec(a.x() + (b.x() - a.x()) * t,
                    a.y() + (b.y() - a.y()) * t, a.z() + (b.z() - a.z()) * t);
        }

        PolyVert lerp(PolyVert other, double t) {
            Vec p = between(v.pos(), other.v.pos(), t);
            Vec n = between(v.normal(), other.v.normal(), t);
            double len = Math.sqrt(n.dot(n));
            n = len > 1e-12 ? n.times(1.0 / len) : v.normal();
            double tu = v.u() + (other.v.u() - v.u()) * t;
            double tv = v.v() + (other.v.v() - v.v()) * t;
            return new PolyVert(new Vertex(p, n, tu, tv),
                    new UV(uv.u() + (other.uv.u() - uv.u()) * t, uv.v() + (other.uv.v() - uv.v()) * t));
        }
    }

    /**
     * Clips a triangle perpendicular to the window plane directly in 3D against the extruded convex prism
     * defined by convexCcw in (u, v). Uses 3D vertex deduplication and 3D triangle area so internal cross-block
     * seams and panel flanges inside the opening are cleanly removed while outside segments stay intact.
     */
    private static List<Tri> clipPerpendicularTriOutsidePrism(Tri tri, PlaneFrame frame, List<UV> convexCcw) {
        var split = new SplitPoly(List.of(
                new PolyVert(tri.a(), frame.project(tri.a().pos())),
                new PolyVert(tri.b(), frame.project(tri.b().pos())),
                new PolyVert(tri.c(), frame.project(tri.c().pos()))));
        var outsideTris = new ArrayList<Tri>(4);
        int m = convexCcw.size();
        for (int k = 0; k < m; k++) {
            if (split.in.size() < 3) break;
            UV e0 = convexCcw.get(k);
            UV e1 = convexCcw.get((k + 1) % m);
            split.clip(e0, e1, true);
            if (split.out.size() >= 3) {
                fanTriangulate(split.out, tri, outsideTris);
            }
        }
        return outsideTris;
    }

    private static double distSq3D(Vec a, Vec b) {
        double dx = a.x() - b.x(), dy = a.y() - b.y(), dz = a.z() - b.z();
        return dx * dx + dy * dy + dz * dz;
    }

    private static ClipOut subtractConvexFromTri(Tri tri, PlaneFrame frame, List<UV> convexCcw,
                                                 boolean collectWallSegments, List<CutSegment> wallSegments) {
        var split = new SplitPoly(List.of(
                new PolyVert(tri.a(), frame.project(tri.a().pos())),
                new PolyVert(tri.b(), frame.project(tri.b().pos())),
                new PolyVert(tri.c(), frame.project(tri.c().pos()))));
        var outsideTris = new ArrayList<Tri>();

        int m = convexCcw.size();
        for (int k = 0; k < m; k++) {
            if (split.in.size() < 3) break;
            UV e0 = convexCcw.get(k);
            UV e1 = convexCcw.get((k + 1) % m);
            split.clip(e0, e1, false);
            if (split.out.size() >= 3) {
                fanTriangulate(split.out, tri, outsideTris);
            }
        }

        var inside = split.in;
        if (inside.size() < 3 || polygonArea2D(inside) <= 1e-10) {
            return new ClipOut(List.of(tri), List.of(), false);
        }

        if (collectWallSegments) {
            for (int i = 0; i < inside.size(); i++) {
                PolyVert a = inside.get(i), b = inside.get((i + 1) % inside.size());
                if (distSq(a.uv(), b.uv()) <= 1e-12) continue;
                PolyVert[] aligned = matchLoopEdge(a, b, convexCcw);
                if (aligned != null) {
                    wallSegments.add(new CutSegment(aligned[0], aligned[1], tri.materialId(), tri.argb(), tri.sourceCell()));
                }
            }
        }
        return new ClipOut(outsideTris, inside, true);
    }

    private static boolean crosses(double dp, double dq) {
        return dp > CLIP_EPS && dq < -CLIP_EPS || dp < -CLIP_EPS && dq > CLIP_EPS;
    }

    // The outside fragment is consumed before clipping against the next edge.
    // Keep one pair of references per polygon, even for highly rounded windows.
    private static final class SplitPoly {
        List<PolyVert> in, out;

        SplitPoly(List<PolyVert> polygon) {
            in = polygon;
        }

        void clip(UV a, UV b, boolean spatial) {
            List<PolyVert> poly = in;
            int n = poly.size();
            // Most edges of a rounded window leave the polygon wholly on one side.
            // On the line itself, vertices must still be included in both halves.
            boolean positive = true, negative = true;
            for (int i = 0; i < n; i++) {
                double d = cross2D(a, b, poly.get(i).uv());
                positive &= d > CLIP_EPS;
                negative &= d < -CLIP_EPS;
                if (!positive && !negative) break;
            }
            if (positive || negative) {
                var side = dedup(poly, spatial);
                in = positive ? side : List.of();
                out = positive ? List.of() : side;
                return;
            }

            var in = new ArrayList<PolyVert>(n + 2);
            var out = new ArrayList<PolyVert>(n + 2);
            for (int i = 0; i < n; i++) {
                PolyVert p = poly.get(i), q = poly.get((i + 1) % n);
                double dp = cross2D(a, b, p.uv()), dq = cross2D(a, b, q.uv());
                if (dp >= -CLIP_EPS) in.add(p);
                if (dp <= CLIP_EPS) out.add(p);
                if (crosses(dp, dq)) {
                    PolyVert mid = p.lerp(q, dp / (dp - dq));
                    in.add(mid);
                    out.add(mid);
                }
            }
            this.in = dedup(in, spatial);
            this.out = dedup(out, spatial);
        }
    }

    private static double distanceSquared(PolyVert a, PolyVert b, boolean spatial) {
        return spatial ? distSq3D(a.v().pos(), b.v().pos()) : distSq(a.uv(), b.uv());
    }

    private static List<PolyVert> dedup(List<PolyVert> pts, boolean spatial) {
        if (pts.size() < 2) return pts;
        List<PolyVert> result = null;
        PolyVert last = pts.getFirst();
        for (int i = 1; i < pts.size(); i++) {
            PolyVert p = pts.get(i);
            if (distanceSquared(last, p, spatial) > 1e-14) {
                last = p;
                if (result != null) result.add(p);
            } else if (result == null) {
                result = new ArrayList<>(pts.subList(0, i));
            }
        }
        if (result == null) result = pts;
        if (result.size() > 1 && distanceSquared(result.getFirst(), last, spatial) <= 1e-14) {
            return result.subList(0, result.size() - 1);
        }
        return result;
    }

    private static List<UV> dedupUv(List<UV> pts) {
        var out = new ArrayList<UV>(pts.size());
        for (var p : pts) {
            if (out.isEmpty() || distSq(out.get(out.size() - 1), p) > 1e-12) out.add(p);
        }
        if (out.size() > 1 && distSq(out.get(0), out.get(out.size() - 1)) <= 1e-12) out.remove(out.size() - 1);
        return out;
    }

    private static void fanTriangulate(List<PolyVert> poly, Tri src, List<Tri> out) {
        if (poly.size() < 3) return;
        Vertex v0 = poly.get(0).v();
        for (int i = 1; i + 1 < poly.size(); i++) {
            Tri t = new Tri(src.originalFaceId(), v0, poly.get(i).v(), poly.get(i + 1).v(),
                    src.materialId(), src.argb(), src.translucent(), src.sourceCell());
            if (t.area2() > 1e-11) out.add(t);
        }
    }

    /** Clip only UVs when finding a cap. No host vertices or outside fragments are needed here. */
    private static final class Overlap {
        private UV[] in = new UV[16], out = new UV[16];

        UV centroid(UV a, UV b, UV c, List<UV> loop) {
            in[0] = a;
            in[1] = b;
            in[2] = c;
            int n = 3;
            for (int k = 0; k < loop.size(); k++) {
                UV from = loop.get(k), to = loop.get((k + 1) % loop.size());
                if (out.length < n * 2) out = new UV[n * 2];
                int count = 0;
                double dp = cross2D(from, to, in[0]);
                for (int i = 0; i < n; i++) {
                    UV p = in[i], q = in[(i + 1) % n];
                    double dq = cross2D(from, to, q);
                    if (dp >= -CLIP_EPS && (count == 0 || distSq(out[count - 1], p) > 1e-14)) {
                        out[count++] = p;
                    }
                    if (crosses(dp, dq)) {
                        double t = dp / (dp - dq);
                        UV mid = new UV(p.u() + (q.u() - p.u()) * t, p.v() + (q.v() - p.v()) * t);
                        if (count == 0 || distSq(out[count - 1], mid) > 1e-14) out[count++] = mid;
                    }
                    dp = dq;
                }
                if (count > 1 && distSq(out[0], out[count - 1]) <= 1e-14) count--;
                if (count < 3) return null;
                UV[] swap = in;
                in = out;
                out = swap;
                n = count;
            }

            double area = 0, su = 0, sv = 0;
            for (int i = 0; i < n; i++) {
                UV p = in[i], q = in[(i + 1) % n];
                area += p.u() * q.v() - q.u() * p.v();
                su += p.u();
                sv += p.v();
            }
            return Math.abs(area) * .5 <= 1e-10 ? null : new UV(su / n, sv / n);
        }
    }

    private static PolyVert[] matchLoopEdge(PolyVert p0, PolyVert p1, List<UV> mask) {
        for (int k = 0; k < mask.size(); k++) {
            UV e0 = mask.get(k), e1 = mask.get((k + 1) % mask.size());
            double len = Math.sqrt(distSq(e0, e1));
            if (len <= 1e-12) continue;
            if (Math.abs(cross2D(e0, e1, p0.uv())) / len <= 1e-6 && Math.abs(cross2D(e0, e1, p1.uv())) / len <= 1e-6) {
                double dot = (p1.uv().u() - p0.uv().u()) * (e1.u() - e0.u()) + (p1.uv().v() - p0.uv().v()) * (e1.v() - e0.v());
                return dot >= 0 ? new PolyVert[]{p0, p1} : new PolyVert[]{p1, p0};
            }
        }
        return null;
    }

    private static List<UV> ensureCcw(List<UV> pts) {
        double area2 = 0;
        for (int i = 0; i < pts.size(); i++) {
            UV a = pts.get(i), b = pts.get((i + 1) % pts.size());
            area2 += a.u() * b.v() - b.u() * a.v();
        }
        if (area2 >= 0) return pts;
        var rev = new ArrayList<>(pts);
        Collections.reverse(rev);
        return List.copyOf(rev);
    }

    private static double polygonArea2D(List<PolyVert> poly) {
        double sum = 0;
        for (int i = 0; i < poly.size(); i++) {
            UV a = poly.get(i).uv(), b = poly.get((i + 1) % poly.size()).uv();
            sum += a.u() * b.v() - b.u() * a.v();
        }
        return Math.abs(sum) * 0.5;
    }

    private static double cross2D(UV a, UV b, UV c) {
        return (b.u() - a.u()) * (c.v() - a.v()) - (b.v() - a.v()) * (c.u() - a.u());
    }

    private static double distSq(UV a, UV b) {
        double du = a.u() - b.u(), dv = a.v() - b.v();
        return du * du + dv * dv;
    }

    private static int addTriIfValid(List<Tri> out, int fid, Vec a, Vec b, Vec c, Vec n,
                                     String mat, int argb, boolean translucent) {
        Vec fn = b.minus(a).cross(c.minus(a));
        if (fn.dot(n) < 0.0) {
            Vec tmp = b;
            b = c;
            c = tmp;
        }
        Tri t = new Tri(fid, new Vertex(a, n, 0, 0), new Vertex(b, n, 1, 0), new Vertex(c, n, 1, 1),
                mat, argb, translucent);
        if (t.area2() > 1e-11) {
            out.add(t);
            return fid + 1;
        }
        return fid;
    }

    private static int addQuadIfValid(List<Tri> out, int fid, Vec p0, Vec p1, Vec p2, Vec p3, Vec n,
                                      String mat, int argb, boolean translucent) {
        fid = addTriIfValid(out, fid, p0, p1, p2, n, mat, argb, translucent);
        fid = addTriIfValid(out, fid, p0, p2, p3, n, mat, argb, translucent);
        return fid;
    }
}
