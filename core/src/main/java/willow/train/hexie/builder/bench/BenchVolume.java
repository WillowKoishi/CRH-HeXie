package willow.train.hexie.builder.bench;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockSpaceOps;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;

/** One oriented volume for the overlay, conflict checks and canonical archive coordinates. */
final class BenchVolume {
    final Cell origin;
    final Face facing;
    final int steps;
    final int width;
    final int height;
    final int length;
    final Cell min;
    final Cell max;

    BenchVolume(Cell origin, Face facing, int width, int height, int length) {
        this.origin = origin;
        this.facing = facing;
        this.steps = BlockStateRotator.cwStepsFromNorth(facing);
        this.width = width;
        this.height = height;
        this.length = length;
        int x = -width / 2;
        int z = -length / 2;
        Cell a = world(new Cell(x, 0, z));
        Cell b = world(new Cell(x + width - 1, height - 1, z + length - 1));
        min = new Cell(Math.min(a.x(), b.x()), Math.min(a.y(), b.y()), Math.min(a.z(), b.z()));
        max = new Cell(Math.max(a.x(), b.x()), Math.max(a.y(), b.y()), Math.max(a.z(), b.z()));
    }

    Cell world(Cell local) {
        return BlockStateRotator.toWorldCell(origin, local, steps);
    }

    Cell local(Cell world) {
        return BlockStateRotator.toLocalCell(origin, world, steps);
    }

    boolean contains(Cell pos) {
        return pos.x() >= min.x() && pos.x() <= max.x()
                && pos.y() >= min.y() && pos.y() <= max.y()
                && pos.z() >= min.z() && pos.z() <= max.z();
    }

    /** Archive traversal is in local X/Y/Z order, including the negative edge for even spans. */
    void visit(BiConsumer<Cell, Cell> visitor) {
        for (int x = -width / 2; x < width - width / 2; x++) {
            for (int y = 0; y < height; y++) {
                for (int z = -length / 2; z < length - length / 2; z++) {
                    Cell local = new Cell(x, y, z);
                    visitor.accept(local, world(local));
                }
            }
        }
    }

    /** The UI lists conflicts in world X/Y/Z order independent of the bench orientation. */
    List<Cell> conflicts(BlockSpace space, Map<Cell, BlockStateData> incoming) {
        List<Cell> occupied = new ArrayList<>();
        for (int x = 0; x <= max.x() - min.x(); x++) {
            for (int y = 0; y <= max.y() - min.y(); y++) {
                for (int z = 0; z <= max.z() - min.z(); z++) {
                    Cell cell = new Cell(min.x() + x, min.y() + y, min.z() + z);
                    if (!BlockSpaceOps.isTargetVacant(space, cell, incoming.get(cell))) occupied.add(cell);
                }
            }
        }
        return List.copyOf(occupied);
    }
}
