package dev.comet.xaeroscanner.utils;

import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShape;

/**
 * 无副作用移动模拟：给定实体和一段位移，返回「经过方块碰撞后实际会走多远」。
 *
 * 复刻 vanilla {@code Entity.move} 的扫掠顺序（Y 先，再按水平位移大小走 X/Z），
 * 但只在临时 AABB 上计算，不移动真实实体、不触发 onGround / 摔落 / 方块事件。
 *
 * 用于替换 SLM 的 MovTasks.simulateMovement（那个实现会 setPos 真实实体）。
 */
public final class MovementSim {

    private static final double EPS = 1.0E-7;

    private MovementSim() {
    }

    public static Vec3d simulate(Entity entity, Vec3d movement) {
        if (movement.lengthSquared() < 1.0E-12) return Vec3d.ZERO;

        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null) return movement;

        Box box = entity.getBoundingBox();
        Iterable<VoxelShape> shapes = mc.world.getBlockCollisions(
                entity,
                box.stretch(movement.x, movement.y, movement.z).expand(EPS)
        );

        return adjust(movement, box, shapes);
    }

    private static Vec3d adjust(Vec3d movement, Box box, Iterable<VoxelShape> shapes) {
        double dx = movement.x;
        double dy = movement.y;
        double dz = movement.z;

        // 1) 竖直
        if (dy != 0.0) {
            for (VoxelShape shape : shapes) {
                Box b = shape.getBoundingBox();
                if (b.maxX <= box.minX + EPS || b.minX >= box.maxX - EPS) continue;
                if (b.maxZ <= box.minZ + EPS || b.minZ >= box.maxZ - EPS) continue;

                if (dy > 0.0 && b.minY >= box.maxY - EPS) {
                    dy = Math.min(dy, Math.max(0.0, b.minY - box.maxY));
                } else if (dy < 0.0 && b.maxY <= box.minY + EPS) {
                    dy = Math.max(dy, Math.min(0.0, b.maxY - box.minY));
                }
            }

            box = box.offset(0.0, dy, 0.0);
        }

        // 2) 水平：先走位移较大的轴，和 vanilla 一致
        boolean xFirst = Math.abs(dx) >= Math.abs(dz);

        if (xFirst) {
            if (dx != 0.0) {
                dx = sweepHorizontal(shapes, box, dx, true);
                box = box.offset(dx, 0.0, 0.0);
            }
            if (dz != 0.0) {
                dz = sweepHorizontal(shapes, box, dz, false);
            }
        } else {
            if (dz != 0.0) {
                dz = sweepHorizontal(shapes, box, dz, false);
                box = box.offset(0.0, 0.0, dz);
            }
            if (dx != 0.0) {
                dx = sweepHorizontal(shapes, box, dx, true);
            }
        }

        return new Vec3d(dx, dy, dz);
    }

    private static double sweepHorizontal(Iterable<VoxelShape> shapes, Box box, double delta, boolean xAxis) {
        for (VoxelShape shape : shapes) {
            Box b = shape.getBoundingBox();

            if (b.maxY <= box.minY + EPS || b.minY >= box.maxY - EPS) continue;

            if (xAxis) {
                if (b.maxZ <= box.minZ + EPS || b.minZ >= box.maxZ - EPS) continue;

                if (delta > 0.0 && b.minX >= box.maxX - EPS) {
                    delta = Math.min(delta, Math.max(0.0, b.minX - box.maxX));
                } else if (delta < 0.0 && b.maxX <= box.minX + EPS) {
                    delta = Math.max(delta, Math.min(0.0, b.maxX - box.minX));
                }
            } else {
                if (b.maxX <= box.minX + EPS || b.minX >= box.maxX - EPS) continue;

                if (delta > 0.0 && b.minZ >= box.maxZ - EPS) {
                    delta = Math.min(delta, Math.max(0.0, b.minZ - box.maxZ));
                } else if (delta < 0.0 && b.maxZ <= box.minZ + EPS) {
                    delta = Math.max(delta, Math.min(0.0, b.maxZ - box.minZ));
                }
            }
        }

        return delta;
    }

    /** 沿某个水平方向走一段距离，是否没有明显被挡。 */
    public static boolean canMove(Entity entity, Vec3d direction, double distance) {
        Vec3d expected = direction.multiply(distance);
        Vec3d actual = simulate(entity, expected);
        return Math.abs(actual.x - expected.x) < 0.01 && Math.abs(actual.z - expected.z) < 0.01;
    }

    /** 抬升 y 格后，碰撞箱是否不被填满（用来判断能不能跳上去）。 */
    public static boolean canStepUp(Entity entity, double y) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null) return false;

        Box raised = entity.getBoundingBox().offset(0.0, y, 0.0);
        return mc.world.isSpaceEmpty(entity, raised);
    }

    /** 某个轴向是否被挡，返回被截断后实际能走的位移。 */
    public static Vec3d simulateAxis(Entity entity, Direction.Axis axis, double distance) {
        Vec3d movement = switch (axis) {
            case X -> new Vec3d(distance, 0.0, 0.0);
            case Y -> new Vec3d(0.0, distance, 0.0);
            case Z -> new Vec3d(0.0, 0.0, distance);
        };

        return simulate(entity, movement);
    }
}
