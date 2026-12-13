package com.bom;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ColorParticleOption;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Một vụ nổ: đếm ngược -> đào hố -> mây nấm -> phóng xạ. */
public class Blast {
    // Chỉnh các số này để đổi độ mạnh (20 tick = 1 giây)
    static final int COUNTDOWN = 20 * 10;
    static final int RADIUS = 32;                  // bán kính hố
    static final int DEPTH = 16;                   // độ sâu hố
    static final int BLOCKS_PER_TICK = 6000;       // giảm xuống nếu máy lag
    static final int CLOUD_TIME = 20 * 15;
    static final int RADIATION_TIME = 20 * 180;
    static final int RADIATION_RADIUS = 48;

    static final int SCORCH_RADIUS = 48;           // bán kính đất cháy xém
    static final int COLUMNS_PER_TICK = 400;

    private static final List<Blast> ACTIVE = new ArrayList<>();

    private final ServerLevel level;
    private final BlockPos center;
    private int age = 0;
    private int x = -RADIUS;
    private int z = -RADIUS;
    private int sx = -SCORCH_RADIUS;
    private int sz = -SCORCH_RADIUS;

    private Blast(ServerLevel level, BlockPos center) {
        this.level = level;
        this.center = center;
    }

    static void start(ServerLevel level, BlockPos center) {
        ACTIVE.add(new Blast(level, center));
    }

    static void clear() {
        ACTIVE.clear();
    }

    static void tickAll() {
        ACTIVE.removeIf(Blast::tick);
    }

    /** Trả về true khi vụ nổ đã kết thúc. */
    private boolean tick() {
        int t = age++ - COUNTDOWN;
        if (t < 0) {
            countdown(-t);
            return false;
        }
        if (t == 0) detonate();
        dig();
        if (x > RADIUS) scorch();          // đào xong mới làm cháy mặt đất
        if (t < 30) fireball(t);
        if (t % 5 == 0) fallout();
        if (t < CLOUD_TIME && t % 4 == 0) mushroomCloud(t);
        if (t % 20 == 0) radiate();
        return t >= RADIATION_TIME;
    }

    private void countdown(int left) {
        if (left % 10 == 0) {
            float pitch = (left / 10) % 2 == 0 ? 0.6f : 1.2f;   // còi hai âm
            level.playSound(null, center, SoundEvents.NOTE_BLOCK_BIT.value(), SoundSource.BLOCKS, 8.0f, pitch);
        }
        if (left % 20 == 0) {
            Component message = Component.literal("☢ BOM NỔ SAU " + (left / 20) + " GIÂY ☢");
            for (ServerPlayer player : level.players()) {
                player.displayClientMessage(message, true);
            }
        }
        particles(ParticleTypes.SMOKE, 0, 0.5, 0, 5, 0.2, 0.2);
    }

    private void detonate() {
        level.playSound(null, center, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.BLOCKS, 20.0f, 0.5f);
        particles(ParticleTypes.EXPLOSION_EMITTER, 0, 2, 0, 30, 10, 4);

        level.playSound(null, center, SoundEvents.LIGHTNING_BOLT_THUNDER, SoundSource.BLOCKS, 20.0f, 0.5f);
        level.playSound(null, center, SoundEvents.WARDEN_SONIC_BOOM, SoundSource.BLOCKS, 20.0f, 0.5f);
        ParticleOptions flash = ColorParticleOption.create(ParticleTypes.FLASH, 0xFFFFFFFF);
        particles(flash, 0, 6, 0, 40, 12, 6);
        particles(ParticleTypes.SONIC_BOOM, 0, 3, 0, 12, 8, 2);
        particles(ParticleTypes.LAVA, 0, 2, 0, 300, 10, 4);

        double range = RADIUS * 1.5;
        Vec3 origin = Vec3.atCenterOf(center);
        for (LivingEntity entity : level.getEntitiesOfClass(LivingEntity.class, new AABB(center).inflate(range))) {
            Vec3 away = entity.position().subtract(origin);
            double power = 1.0 - away.length() / range;
            if (power <= 0) continue;
            entity.hurtServer(level, level.damageSources().explosion(null, null), (float) (120 * power));
            entity.igniteForSeconds(8);
            entity.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, (int) (20 + 80 * power), 0));
            entity.addEffect(new MobEffectInstance(MobEffects.NAUSEA, 200, 0));
            entity.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 160, 1));
            Vec3 push = away.normalize().scale(4 * power);
            entity.push(push.x, push.y + power, push.z);
            entity.hurtMarked = true;
        }
    }

    /** Đào dần từng cột để game không bị đứng hình. */
    private void dig() {
        int budget = BLOCKS_PER_TICK;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        while (x <= RADIUS && budget > 0) {
            double flat = (double) (x * x + z * z) / (RADIUS * RADIUS);
            if (flat <= 1) {
                double curve = Math.sqrt(1 - flat);
                int bottom = -(int) (DEPTH * curve);
                int top = (int) (RADIUS * curve);
                for (int y = top; y >= bottom; y--) {
                    pos.set(center.getX() + x, center.getY() + y, center.getZ() + z);
                    BlockState state = level.getBlockState(pos);
                    // bỏ qua không khí và khối không phá được (bedrock...)
                    if (state.isAir() || state.getDestroySpeed(level, pos) < 0) continue;
                    level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                    budget--;
                }
            }
            if (++z > RADIUS) {
                z = -RADIUS;
                x++;
            }
        }
    }

    /** Cầu lửa phình to trong 1,5 giây đầu. */
    private void fireball(int t) {
        double r = 3 + t * 0.5;
        particles(new DustParticleOptions(0xFFF2A0, 4.0f), 0, 4, 0, 150, r / 3, r / 4);
        particles(new DustParticleOptions(0xFF6A00, 4.0f), 0, 4, 0, 250, r / 2, r / 3);
        particles(new DustParticleOptions(0xB01500, 4.0f), 0, 4, 0, 150, r * 0.7, r / 2);
        particles(ParticleTypes.FLAME, 0, 4, 0, 100, r / 2, r / 3);
    }

    /** Tro bụi rơi khắp vùng. */
    private void fallout() {
        particles(ParticleTypes.WHITE_ASH, 0, 12, 0, 250, 20, 8);
        particles(ParticleTypes.ASH, 0, 6, 0, 250, 20, 6);
    }

    /** Cây thành than, lá bay mất, mặt đất cháy đen và nhiễm xạ. */
    private void scorch() {
        int budget = COLUMNS_PER_TICK;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        while (sx <= SCORCH_RADIUS && budget > 0) {
            if (sx * sx + sz * sz <= SCORCH_RADIUS * SCORCH_RADIUS) {
                scorchColumn(pos, center.getX() + sx, center.getZ() + sz);
                budget--;
            }
            if (++sz > SCORCH_RADIUS) {
                sz = -SCORCH_RADIUS;
                sx++;
            }
        }
    }

    private void scorchColumn(BlockPos.MutableBlockPos pos, int bx, int bz) {
        int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz) - 1;
        for (int y = top; y > top - 32; y--) {
            pos.set(bx, y, bz);
            BlockState state = level.getBlockState(pos);
            if (state.isAir()) continue;
            // giữ nguyên nước, bedrock và rương đồ
            if (!state.getFluidState().isEmpty() || state.hasBlockEntity()
                    || state.getDestroySpeed(level, pos) < 0) return;
            if (state.is(BlockTags.LEAVES)) {
                put(pos, Blocks.AIR);
            } else if (state.is(BlockTags.LOGS)) {
                put(pos, Blocks.BASALT);
            } else if (state.getCollisionShape(level, pos).isEmpty()) {
                put(pos, Blocks.AIR);      // cỏ, hoa...
            } else {
                double roll = level.random.nextDouble();
                Block ground = roll < 0.25 ? BomMod.contaminatedSoil
                        : roll < 0.60 ? Blocks.BLACKSTONE
                        : roll < 0.80 ? Blocks.BASALT
                        : roll < 0.88 ? Blocks.MAGMA_BLOCK
                        : Blocks.COARSE_DIRT;
                put(pos, ground);
                BlockPos above = pos.above();
                if (level.random.nextDouble() < 0.04 && level.getBlockState(above).isAir()) {
                    put(above, Blocks.FIRE);
                }
                return;
            }
        }
    }

    private void put(BlockPos pos, Block block) {
        level.setBlock(pos, block.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
    }

    private void mushroomCloud(int t) {
        double height = Math.min(45, t * 0.6);
        // thân nấm
        for (double y = -DEPTH / 2.0; y < height; y += 3) {
            particles(ParticleTypes.CAMPFIRE_SIGNAL_SMOKE, 0, y, 0, 6, 2.5, 1.5);
        }
        particles(ParticleTypes.FLAME, 0, height, 0, 80, 5, 2);
        // mũ nấm
        particles(ParticleTypes.CAMPFIRE_SIGNAL_SMOKE, 0, height + 3, 0, 60, 7, 3);
        for (int i = 0; i < 24; i++) {
            double angle = i * Math.PI * 2 / 24;
            particles(ParticleTypes.CAMPFIRE_SIGNAL_SMOKE,
                    Math.cos(angle) * 14, height, Math.sin(angle) * 14, 3, 1.5, 1);
        }
        // sóng xung kích
        if (t < 40) {
            for (int i = 0; i < 48; i++) {
                double angle = i * Math.PI * 2 / 48;
                particles(ParticleTypes.LARGE_SMOKE,
                        Math.cos(angle) * t * 1.5, 1, Math.sin(angle) * t * 1.5, 4, 1, 0.5);
            }
        }
    }

    private void radiate() {
        particles(ParticleTypes.HAPPY_VILLAGER, 0, 0, 0, 200, RADIATION_RADIUS / 2.0, 5);
        AABB zone = new AABB(center).inflate(RADIATION_RADIUS);
        for (LivingEntity entity : level.getEntitiesOfClass(LivingEntity.class, zone)) {
            if (entity.distanceToSqr(Vec3.atCenterOf(center)) > RADIATION_RADIUS * RADIATION_RADIUS) continue;
            entity.addEffect(new MobEffectInstance(MobEffects.WITHER, 60, 0));
            entity.addEffect(new MobEffectInstance(MobEffects.HUNGER, 100, 1));
            entity.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 100, 0));
        }
    }

    private void particles(ParticleOptions type, double dx, double dy, double dz,
                           int count, double spread, double spreadY) {
        level.sendParticles(type, true, true,
                center.getX() + 0.5 + dx, center.getY() + dy, center.getZ() + 0.5 + dz,
                count, spread, spreadY, spread, 0.01);
    }
}
