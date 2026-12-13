package willow.train.hexie.mc.neoforge1211.builder;

import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CarriageAssemblyBenchGeometryTest {

    @Test
    void floppyRestsFlushAboveTabletopWithoutZFightingOrObstacleOverlap() {
        double bottomY = CarriageAssemblyBenchGeometry.floppyBottomY();
        assertTrue(bottomY > CarriageAssemblyBenchGeometry.TABLETOP_TOP_Y,
                "Floppy bottom face must sit strictly above tabletop surface to prevent Z-fighting: " + bottomY);
        assertTrue(bottomY - CarriageAssemblyBenchGeometry.TABLETOP_TOP_Y < 0.01,
                "Floppy lift must remain flush (< 0.01 blocks): " + (bottomY - CarriageAssemblyBenchGeometry.TABLETOP_TOP_Y));

        // Conservative bounding radius for the rotated square floppy sprite on XZ plane
        double halfDiag = CarriageAssemblyBenchGeometry.renderedFloppyWidth() * Math.sqrt(2.0) * 0.5;
        double minX = CarriageAssemblyBenchGeometry.FLOPPY_CENTER_X - halfDiag;
        double maxX = CarriageAssemblyBenchGeometry.FLOPPY_CENTER_X + halfDiag;
        double minZ = CarriageAssemblyBenchGeometry.FLOPPY_CENTER_Z - halfDiag;
        double maxZ = CarriageAssemblyBenchGeometry.FLOPPY_CENTER_Z + halfDiag;

        assertTrue(minX >= CarriageAssemblyBenchGeometry.TABLETOP_MIN_X
                        && maxX <= CarriageAssemblyBenchGeometry.TABLETOP_MAX_X,
                "Floppy X span must stay strictly inside tabletop: [" + minX + ", " + maxX + "]");
        assertTrue(minZ >= CarriageAssemblyBenchGeometry.TABLETOP_MIN_Z
                        && maxZ <= CarriageAssemblyBenchGeometry.TABLETOP_MAX_Z,
                "Floppy Z span must stay strictly inside tabletop: [" + minZ + ", " + maxZ + "]");

        assertTrue(minZ > CarriageAssemblyBenchGeometry.BACKBOARD_MAX_Z,
                "Floppy must stay strictly in front of backboard: minZ=" + minZ);
        assertTrue(minX > CarriageAssemblyBenchGeometry.AIRBRUSH_MAX_X,
                "Floppy must stay strictly clear of airbrush/hose on left: minX=" + minX);
        assertTrue(maxX < CarriageAssemblyBenchGeometry.MONITOR_MIN_X,
                "Floppy must stay strictly clear of monitor on right: maxX=" + maxX);
    }

    @Test
    void allFourFacingRotationsMatchBlockstateAndStayInsidePrimaryBlock() {
        assertEquals(0.0f, CarriageAssemblyBenchGeometry.facingYawDegrees(Direction.EAST), 1e-6f);
        assertEquals(-90.0f, CarriageAssemblyBenchGeometry.facingYawDegrees(Direction.SOUTH), 1e-6f);
        assertEquals(180.0f, CarriageAssemblyBenchGeometry.facingYawDegrees(Direction.WEST), 1e-6f);
        assertEquals(90.0f, CarriageAssemblyBenchGeometry.facingYawDegrees(Direction.NORTH), 1e-6f);

        for (Direction dir : new Direction[]{Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST}) {
            double rx = CarriageAssemblyBenchGeometry.rotatePointX(
                    CarriageAssemblyBenchGeometry.FLOPPY_CENTER_X,
                    CarriageAssemblyBenchGeometry.FLOPPY_CENTER_Z, dir);
            double rz = CarriageAssemblyBenchGeometry.rotatePointZ(
                    CarriageAssemblyBenchGeometry.FLOPPY_CENTER_X,
                    CarriageAssemblyBenchGeometry.FLOPPY_CENTER_Z, dir);
            assertTrue(rx > 0.0 && rx < 1.0 && rz > 0.0 && rz < 1.0,
                    "Floppy center must stay inside primary block [0, 1]^2 for " + dir + ": (" + rx + ", " + rz + ")");

            // Verify right-handed PoseStack Ry(facingYawDegrees) around (0.5, 0.5) matches rotatePointX/Z exactly.
            double rad = Math.toRadians(CarriageAssemblyBenchGeometry.facingYawDegrees(dir));
            double dx = CarriageAssemblyBenchGeometry.FLOPPY_CENTER_X - 0.5;
            double dz = CarriageAssemblyBenchGeometry.FLOPPY_CENTER_Z - 0.5;
            double poseX = 0.5 + dx * Math.cos(rad) + dz * Math.sin(rad);
            double poseZ = 0.5 - dx * Math.sin(rad) + dz * Math.cos(rad);
            assertEquals(rx, poseX, 1e-6, "PoseStack X mismatch for " + dir);
            assertEquals(rz, poseZ, 1e-6, "PoseStack Z mismatch for " + dir);
        }
    }
}
