package dev.hexie.renderer.sodium.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(VertexBuffer.class)
public interface SectionBufferAccessor {
    @Accessor("vertexBufferId") int hexie$sectionBuffer();
    @Accessor("indexCount") int hexie$sectionCount();
    @Accessor("sequentialIndices") RenderSystem.AutoStorageIndexBuffer hexie$sectionIndices();
}
