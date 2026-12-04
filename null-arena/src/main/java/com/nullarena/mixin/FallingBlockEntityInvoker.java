package com.nullarena.mixin;

import net.minecraft.block.BlockState;
import net.minecraft.entity.FallingBlockEntity;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Avoid spawnFromBlock: that method removes the world block at the spawn position. */
@Mixin(FallingBlockEntity.class)
public interface FallingBlockEntityInvoker {
    @Invoker("<init>")
    static FallingBlockEntity nullArena$create(World world, double x, double y, double z, BlockState state) {
        throw new AssertionError("Mixin constructor invoker was not applied");
    }
}
