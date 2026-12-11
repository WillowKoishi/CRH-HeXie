package willow.train.hexie.base.collision;

import java.util.List;
import java.util.Objects;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Pure-Java client-side arbitrary-shape, arbitrary-angle entity collision solver (Immersive-Vehicles-style
 * independent vehicle physics, zero dependency on Minecraft's native {@code VoxelShape} / {@code Entity.collide}).
 *
 * <p>Uses zero-allocation {@link ConvexShape} 3D SAT MTV depenetration + continuous Swept SAT collide-and-slide
 * + world-up step-up against a pre-baked {@link CarriageCollisionVolume} inside any 3D {@link SupportFrame}.
 */
public final class CarriageEntityCollision {
    public static final double BROAD_PHASE_MARGIN = 0.65;
    private static final double SKIN = 1.0e-4;
    private static final double CONTACT_EPS = 1.0e-5;
    public static final double FLOOR_SEAM_MAX_LIP = 0.06;
    private static final double FLOOR_SEAM_MIN_DROP = 0.02;
    private static final double FLOOR_SNAP_PROBE_DEPTH = 0.08;
    private static final int MAX_SLIDE_ITERS = 6;
    private static final int MAX_DEPEN_ITERS = 6;

    public record Resolution(
            Vec resolvedWorldMovement,
            Vec contactWorldNormal,
            boolean collided,
            boolean landedOnFloor,
            boolean hitCeiling,
            boolean horizontalCollision
    ) {
        public static Resolution none(Vec movement) {
            return new Resolution(movement, Vec.ZERO, false, false, false, false);
        }
    }

    private CarriageEntityCollision() {}

    public static Resolution resolveAgainstVolume(
            AABB worldEntityBox,
            Vec worldMovement,
            SupportFrame prevFrame,
            SupportFrame currFrame,
            CarriageCollisionVolume volume,
            boolean carriedByThis,
            boolean onGround,
            double maxStepHeight) {
        return resolveAgainstVolume(worldEntityBox, worldMovement, prevFrame, currFrame,
                volume, carriedByThis, onGround, maxStepHeight, new CarriageCollisionVolume.QueryScratch());
    }

    /**
     * Resolves an entity's world-space movement against one carriage's cached {@link CarriageCollisionVolume}
     * using reusable {@code scratch} for minimal GC overhead.
     */
    public static Resolution resolveAgainstVolume(
            AABB worldEntityBox,
            Vec worldMovement,
            SupportFrame prevFrame,
            SupportFrame currFrame,
            CarriageCollisionVolume volume,
            boolean carriedByThis,
            boolean onGround,
            double maxStepHeight,
            CarriageCollisionVolume.QueryScratch scratch) {
        return resolveAgainstVolume(worldEntityBox, worldMovement, prevFrame, currFrame,
                null, null, volume, carriedByThis, onGround, maxStepHeight, scratch);
    }

    /**
     * Resolves an entity's world-space movement against one carriage's cached {@link CarriageCollisionVolume}.
     * When {@code !carriedByThis} and {@code carrierPrevFrame != null && carrierCurrFrame != null}
     * (player is carried by an adjacent carriage across a gangway), uses exact relative motion
     * {@code carMotion - carrierMotion} matching {@code H:\hexie}'s {@code MixinCarriagePlayerCollision}.
     */
    public static Resolution resolveAgainstVolume(
            AABB worldEntityBox,
            Vec worldMovement,
            SupportFrame prevFrame,
            SupportFrame currFrame,
            SupportFrame carrierPrevFrame,
            SupportFrame carrierCurrFrame,
            CarriageCollisionVolume volume,
            boolean carriedByThis,
            boolean onGround,
            double maxStepHeight,
            CarriageCollisionVolume.QueryScratch scratch) {
        Objects.requireNonNull(worldEntityBox, "worldEntityBox");
        Objects.requireNonNull(worldMovement, "worldMovement");
        Objects.requireNonNull(currFrame, "currFrame");
        if (volume == null || volume.isEmpty() || volume.localEnvelope() == null) {
            return Resolution.none(worldMovement);
        }

        double wcx = (worldEntityBox.min().x() + worldEntityBox.max().x()) * 0.5;
        double wcy = (worldEntityBox.min().y() + worldEntityBox.max().y()) * 0.5;
        double wcz = (worldEntityBox.min().z() + worldEntityBox.max().z()) * 0.5;
        Vec worldCenter = new Vec(wcx, wcy, wcz);

        // For non-carried entities vs a moving carriage, sweep continuously from prevFrame -> currFrame.
        // If already carried by another carriage (gangway transfer), back-project worldCenter through
        // the carrier's frame step so relative sweep is strictly (carMotion - carrierMotion).
        boolean hasCarrierRef = !carriedByThis && carrierPrevFrame != null && carrierCurrFrame != null;
        boolean relativeSweep = !carriedByThis && prevFrame != null && (!prevFrame.equals(currFrame) || hasCarrierRef);
        SupportFrame startFrame = relativeSweep ? prevFrame : currFrame;
        ConvexShape.OrientedBox entityObb;
        Vec startLocalCenter;
        Vec localMove;
        Vec effectiveWorldMove;
        if (carriedByThis) {
            // A carried entity stands upright inside this carriage's frame (matching CarriagePlayerRenderPose):
            // using a carriage-local axis-aligned box prevents 45-deg yaw width swelling (sqrt(2)x) and
            // curve cant/hunting lateral leaning that would otherwise trigger sideways Phase-1 MTV shoves.
            double halfW = (worldEntityBox.max().x() - worldEntityBox.min().x()) * 0.5;
            double halfD = (worldEntityBox.max().z() - worldEntityBox.min().z()) * 0.5;
            double height = worldEntityBox.max().y() - worldEntityBox.min().y();
            Vec localFeet = currFrame.local(new Vec(wcx, worldEntityBox.min().y(), wcz));
            AABB localEntityBox = new AABB(
                    localFeet.x() - halfW, localFeet.y(), localFeet.z() - halfD,
                    localFeet.x() + halfW, localFeet.y() + height, localFeet.z() + halfD);
            entityObb = ConvexShape.OrientedBox.fromAabb(localEntityBox);
            startLocalCenter = new Vec(localFeet.x(), localFeet.y() + height * 0.5, localFeet.z());
            // Keep gravity/jumping along carriage-local Y so banked curves (cant/roll) and hunting sway
            // never project -0.0784 gravity into sideways floor drift; map horizontal walking onto the
            // carriage floor plane at full speed.
            double hx = worldMovement.x();
            double hz = worldMovement.z();
            double horizLenSq = hx * hx + hz * hz;
            double lx = 0.0;
            double lz = 0.0;
            if (horizLenSq > 1.0e-18) {
                lx = hx * currFrame.x().x() + hz * currFrame.x().z();
                lz = hx * currFrame.z().x() + hz * currFrame.z().z();
                double projLenSq = lx * lx + lz * lz;
                if (projLenSq > 1.0e-18) {
                    double scale = Math.sqrt(horizLenSq / projLenSq);
                    lx *= scale;
                    lz *= scale;
                } else {
                    Vec fallback = worldVectorToLocal(currFrame, new Vec(hx, 0.0, hz));
                    lx = fallback.x();
                    lz = fallback.z();
                }
            }
            localMove = new Vec(lx, worldMovement.y(), lz);
            effectiveWorldMove = currFrame.rotateVectorToWorld(localMove);
        } else if (hasCarrierRef && relativeSweep) {
            Vec prevWorldCenter = carrierPrevFrame.world(carrierCurrFrame.local(worldCenter));
            Vec shift = prevWorldCenter.subtract(worldCenter);
            AABB prevWorldBox = new AABB(worldEntityBox.min().add(shift), worldEntityBox.max().add(shift));
            entityObb = ConvexShape.OrientedBox.fromWorldAabbInFrame(prevWorldBox, startFrame);
            startLocalCenter = startFrame.local(prevWorldCenter);
            localMove = currFrame.local(worldCenter.add(worldMovement)).subtract(startLocalCenter);
            effectiveWorldMove = currFrame.rotateVectorToWorld(localMove);
        } else {
            entityObb = ConvexShape.OrientedBox.fromWorldAabbInFrame(worldEntityBox, startFrame);
            startLocalCenter = startFrame.local(worldCenter);
            localMove = relativeSweep
                    ? currFrame.local(worldCenter.add(worldMovement)).subtract(startLocalCenter)
                    : worldVectorToLocal(currFrame, worldMovement);
            effectiveWorldMove = relativeSweep ? currFrame.rotateVectorToWorld(localMove) : worldMovement;
        }
        AABB broadLocal = AabbCollisionSolver.inflate(
                AabbCollisionSolver.expandTowards(entityObb.localBounds(), localMove),
                BROAD_PHASE_MARGIN + Math.max(0.0, maxStepHeight));
        if (!AabbCollisionSolver.intersects(broadLocal, volume.localEnvelope())) {
            return Resolution.none(worldMovement);
        }

        List<ConvexShape> candidates = volume.queryShapes(broadLocal, scratch);
        if (candidates.isEmpty()) {
            return Resolution.none(worldMovement);
        }

        SlideResult direct = solveSlide(entityObb, localMove, candidates, currFrame, onGround, scratch.sat);

        // Step-up onto stairs/thresholds using progressive minimal lifts so doorway lintels
        // (e.g. 2.125 m above floor on end faces) never block stepping onto low 0.06..0.15 m thresholds.
        SlideResult chosen = direct;
        boolean canStep = maxStepHeight > 0.0 && (onGround || direct.landed) && direct.horizontalHit;
        if (canStep) {
            Vec localHoriz = carriedByThis
                    ? new Vec(localMove.x(), 0.0, localMove.z())
                    : worldVectorToLocal(currFrame, new Vec(effectiveWorldMove.x(), 0.0, effectiveWorldMove.z()));
            Vec directWorld = currFrame.rotateVectorToWorld(direct.totalDisplacement);
            double bestHorizSq = directWorld.x() * directWorld.x() + directWorld.z() * directWorld.z();
            double[] stepHeights = { Math.min(0.15, maxStepHeight), Math.min(0.32, maxStepHeight), maxStepHeight };
            double prevTried = -1.0;
            for (double tryLift : stepHeights) {
                if (tryLift <= 1.0e-4 || Math.abs(tryLift - prevTried) < 1.0e-4) continue;
                prevTried = tryLift;
                Vec localUp = carriedByThis
                        ? new Vec(0.0, tryLift, 0.0)
                        : worldVectorToLocal(currFrame, new Vec(0.0, tryLift, 0.0));
                SlideResult up = solveSlide(entityObb, localUp, candidates, currFrame, false, scratch.sat);
                if (up.totalDisplacement.lengthSquared() <= 1.0e-8) continue;
                ConvexShape.OrientedBox lifted = entityObb.translated(up.totalDisplacement);
                SlideResult across = solveSlide(lifted, localHoriz, candidates, currFrame, true, scratch.sat);
                ConvexShape.OrientedBox movedAcross = lifted.translated(across.totalDisplacement);
                SlideResult down = solveSlide(movedAcross, up.totalDisplacement.scale(-1.0), candidates, currFrame, false, scratch.sat);

                Vec steppedLocal = up.totalDisplacement.add(across.totalDisplacement).add(down.totalDisplacement);
                Vec steppedWorld = currFrame.rotateVectorToWorld(steppedLocal);
                double steppedHorizSq = steppedWorld.x() * steppedWorld.x() + steppedWorld.z() * steppedWorld.z();
                if (steppedHorizSq > bestHorizSq + 1.0e-6) {
                    bestHorizSq = steppedHorizSq;
                    chosen = new SlideResult(
                            steppedLocal,
                            down.landed ? down.contactNormal : direct.contactNormal,
                            true,
                            direct.landed || down.landed,
                            direct.ceiling || up.ceiling,
                            across.horizontalHit);
                    if (!across.horizontalHit) {
                        break;
                    }
                }
            }
        }

        // Smooth downward floor-snap on crests/slopes so carried entities stay grounded instead of floating 1 tick
        if (carriedByThis && onGround && (!chosen.landed || localMove.y() > 0.0)
                && localMove.y() <= 0.02 && localMove.y() >= -0.10) {
            SlideResult snapped = probeFloorSnap(
                    entityObb.translated(chosen.totalDisplacement),
                    chosen,
                    candidates,
                    currFrame,
                    scratch.sat);
            if (snapped != null) {
                chosen = snapped;
            }
        }

        if (!chosen.collided) {
            return Resolution.none(worldMovement);
        }

        Vec finalWorldMove = relativeSweep
                ? currFrame.world(startLocalCenter.add(chosen.totalDisplacement)).subtract(worldCenter)
                : currFrame.rotateVectorToWorld(chosen.totalDisplacement);
        Vec worldNormal = chosen.contactNormal.lengthSquared() > 1.0e-9
                ? currFrame.rotateVectorToWorld(chosen.contactNormal) : Vec.ZERO;
        return new Resolution(finalWorldMove, worldNormal, true, chosen.landed, chosen.ceiling, chosen.horizontalHit);
    }

    private record SlideResult(
            Vec totalDisplacement,
            Vec contactNormal,
            boolean collided,
            boolean landed,
            boolean ceiling,
            boolean horizontalHit
    ) {}

    private static SlideResult probeFloorSnap(
            ConvexShape.OrientedBox resolvedObb,
            SlideResult chosen,
            List<ConvexShape> candidates,
            SupportFrame currFrame,
            ConvexShape.SatScratch sat) {
        double earliestT = 2.0;
        double hnx = 0.0, hny = 0.0, hnz = 0.0;
        boolean hit = false;
        double dy = -FLOOR_SNAP_PROBE_DEPTH;
        for (int i = 0; i < candidates.size(); i++) {
            ConvexShape cand = candidates.get(i);
            if (ConvexShape.sweep(resolvedObb, 0.0, dy, 0.0, cand, sat) && sat.tFirst < earliestT) {
                earliestT = sat.tFirst;
                hnx = sat.nx; hny = sat.ny; hnz = sat.nz;
                hit = true;
            } else if (ConvexShape.overlapMtv(resolvedObb, cand, sat) && sat.bestDepth > 0.0) {
                double into = dy * sat.ny;
                if (into < -1.0e-12 && 0.0 < earliestT) {
                    earliestT = 0.0;
                    hnx = sat.nx; hny = sat.ny; hnz = sat.nz;
                    hit = true;
                }
            }
        }
        if (!hit) {
            return null;
        }
        double wny = currFrame.x().y() * hnx + currFrame.y().y() * hny + currFrame.z().y() * hnz;
        if (wny <= PlayerCarrySolver.FLOOR_NORMAL_MIN_Y) {
            return null;
        }
        double safeT = Math.max(0.0, earliestT - (SKIN / FLOOR_SNAP_PROBE_DEPTH));
        double snapY = dy * safeT;
        return new SlideResult(
                new Vec(chosen.totalDisplacement.x(), chosen.totalDisplacement.y() + snapY, chosen.totalDisplacement.z()),
                new Vec(hnx, hny, hnz),
                true,
                true,
                chosen.ceiling,
                chosen.horizontalHit);
    }

    private static SlideResult solveSlide(ConvexShape.OrientedBox startObb, Vec localMove,
                                          List<ConvexShape> candidates, SupportFrame currFrame,
                                          boolean onGround, ConvexShape.SatScratch sat) {
        ConvexShape.OrientedBox cur = startObb;
        double totalX = 0.0, totalY = 0.0, totalZ = 0.0;
        double lastNx = 0.0, lastNy = 0.0, lastNz = 0.0;
        boolean collided = false;
        boolean landed = false;
        boolean ceiling = false;
        boolean horiz = false;

        // Phase 1: Static 3D SAT MTV depenetration (zero allocations per candidate!)
        for (int iter = 0; iter < MAX_DEPEN_ITERS; iter++) {
            double bestDepth = 0.0;
            double bnx = 0.0, bny = 0.0, bnz = 0.0;
            boolean found = false;
            for (int i = 0; i < candidates.size(); i++) {
                if (ConvexShape.overlapMtv(cur, candidates.get(i), sat) && sat.bestDepth > bestDepth) {
                    bestDepth = sat.bestDepth;
                    bnx = sat.nx; bny = sat.ny; bnz = sat.nz;
                    found = true;
                }
            }
            if (!found || bestDepth < CONTACT_EPS) break;
            double pushMag = bestDepth + SKIN;
            double px = bnx * pushMag, py = bny * pushMag, pz = bnz * pushMag;
            cur = cur.translated(px, py, pz);
            totalX += px; totalY += py; totalZ += pz;
            lastNx = bnx; lastNy = bny; lastNz = bnz;
            collided = true;
            double wny = currFrame.x().y() * bnx + currFrame.y().y() * bny + currFrame.z().y() * bnz;
            if (wny > PlayerCarrySolver.FLOOR_NORMAL_MIN_Y) landed = true;
            else if (wny < -PlayerCarrySolver.FLOOR_NORMAL_MIN_Y) ceiling = true;
            else horiz = true;
        }

        // Phase 2: Continuous 3D Swept SAT collide-and-slide with 2-plane corner crease projection
        double depenY = totalY;
        boolean sweepLanded = false;
        double remX = localMove.x(), remY = localMove.y(), remZ = localMove.z();
        double prevNx = 0.0, prevNy = 0.0, prevNz = 0.0;
        boolean hasPrevNormal = false;
        for (int iter = 0; iter < MAX_SLIDE_ITERS; iter++) {
            double remLenSq = remX * remX + remY * remY + remZ * remZ;
            if (remLenSq < 1.0e-12) break;

            double earliestT = 2.0;
            double hnx = 0.0, hny = 0.0, hnz = 0.0;
            ConvexShape hitCand = null;
            boolean hit = false;
            for (int i = 0; i < candidates.size(); i++) {
                ConvexShape cand = candidates.get(i);
                if (ConvexShape.sweep(cur, remX, remY, remZ, cand, sat) && sat.tFirst < earliestT) {
                    earliestT = sat.tFirst;
                    hnx = sat.nx; hny = sat.ny; hnz = sat.nz;
                    hitCand = cand;
                    hit = true;
                } else if (ConvexShape.overlapMtv(cur, cand, sat) && sat.bestDepth > 0.0) {
                    // Catch sub-CONTACT_EPS shallow penetrations where sweep tEnter < 0 fails testSweepAxis
                    double into = remX * sat.nx + remY * sat.ny + remZ * sat.nz;
                    if (into < -1.0e-12 && 0.0 < earliestT) {
                        earliestT = 0.0;
                        hnx = sat.nx; hny = sat.ny; hnz = sat.nz;
                        hitCand = cand;
                        hit = true;
                    }
                }
            }
            if (!hit) {
                cur = cur.translated(remX, remY, remZ);
                totalX += remX; totalY += remY; totalZ += remZ;
                break;
            }

            collided = true;
            double remLen = Math.sqrt(remLenSq);
            double safeT = Math.max(0.0, earliestT - (SKIN / Math.max(remLen, 1.0e-6)));
            double sx = remX * safeT, sy = remY * safeT, sz = remZ * safeT;
            cur = cur.translated(sx, sy, sz);
            totalX += sx; totalY += sy; totalZ += sz;
            lastNx = hnx; lastNy = hny; lastNz = hnz;

            double wny = currFrame.x().y() * hnx + currFrame.y().y() * hny + currFrame.z().y() * hnz;
            if (wny > PlayerCarrySolver.FLOOR_NORMAL_MIN_Y) {
                landed = true;
                sweepLanded = true;
            } else if (wny < -PlayerCarrySolver.FLOOR_NORMAL_MIN_Y) {
                ceiling = true;
            } else {
                // Eliminate internal floor-block seam snags and micro-lips (<= FLOOR_SEAM_MAX_LIP)
                if ((onGround || landed) && hitCand != null) {
                    AABB candBounds = hitCand.localBounds();
                    double entityMinY = cur.localBounds().min().y();
                    double lip = candBounds.max().y() - entityMinY;
                    if (lip <= FLOOR_SEAM_MAX_LIP && lip > -FLOOR_SEAM_MIN_DROP) {
                        double liftY = Math.max(0.0, lip) + SKIN;
                        ConvexShape.OrientedBox lifted = cur.translated(0.0, liftY, 0.0);
                        boolean liftClear = true;
                        for (int ci = 0; ci < candidates.size(); ci++) {
                            if (ConvexShape.overlapMtv(lifted, candidates.get(ci), sat) && sat.bestDepth > CONTACT_EPS) {
                                liftClear = false;
                                break;
                            }
                        }
                        if (liftClear) {
                            cur = lifted;
                            totalY += liftY;
                            landed = true;
                            sweepLanded = true;
                            lastNx = 0.0; lastNy = 1.0; lastNz = 0.0;
                            double left = 1.0 - safeT;
                            remX *= left; remY *= left; remZ *= left;
                            if (remY < 0.0) {
                                remY = 0.0;
                            }
                            continue;
                        }
                    }
                }
                horiz = true;
            }

            double left = 1.0 - safeT;
            remX *= left; remY *= left; remZ *= left;
            double intoPlane = remX * hnx + remY * hny + remZ * hnz;
            if (intoPlane < 0.0) {
                remX -= hnx * intoPlane;
                remY -= hny * intoPlane;
                remZ -= hnz * intoPlane;
            }
            // If sliding into a second non-parallel plane (angled corner), project along the 2-plane crease
            if (hasPrevNormal) {
                double dotPrev = remX * prevNx + remY * prevNy + remZ * prevNz;
                if (dotPrev < -1.0e-9) {
                    double cx = prevNy * hnz - prevNz * hny;
                    double cy = prevNz * hnx - prevNx * hnz;
                    double cz = prevNx * hny - prevNy * hnx;
                    double cLenSq = cx * cx + cy * cy + cz * cz;
                    if (cLenSq > 1.0e-8) {
                        double proj = (remX * cx + remY * cy + remZ * cz) / cLenSq;
                        remX = cx * proj;
                        remY = cy * proj;
                        remZ = cz * proj;
                    } else {
                        remX = remY = remZ = 0.0;
                    }
                }
            }
            prevNx = hnx; prevNy = hny; prevNz = hnz;
            hasPrevNormal = true;
        }

        // If Phase 2 genuinely jumped/lifted upward off the floor without re-landing, do not report grounded from Phase 1 depenetration.
        if (!sweepLanded && (totalY - depenY) > 0.02) {
            landed = false;
        }
        return new SlideResult(new Vec(totalX, totalY, totalZ), new Vec(lastNx, lastNy, lastNz),
                collided, landed, ceiling, horiz);
    }

    /** Projects a world-space free vector (displacement/velocity) into a {@link SupportFrame}'s local basis. */
    public static Vec worldVectorToLocal(SupportFrame frame, Vec worldVec) {
        return new Vec(
                worldVec.x() * frame.x().x() + worldVec.y() * frame.x().y() + worldVec.z() * frame.x().z(),
                worldVec.x() * frame.y().x() + worldVec.y() * frame.y().y() + worldVec.z() * frame.y().z(),
                worldVec.x() * frame.z().x() + worldVec.y() * frame.z().y() + worldVec.z() * frame.z().z());
    }
}
