package com.stagelite.client.screen;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.stagelite.blockentity.StageLightBlockEntity;
import com.stagelite.client.video.VideoScreens;
import com.stagelite.network.BrowserInputPacket;
import com.stagelite.network.ModNetwork;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import org.joml.Matrix4f;

/**
 * Vista a pantalla completa del navegador de una pantalla/proyector: se maneja con el mouse y el teclado como un navegador.
 * Lo que hace el presentador se reenvia a los demas jugadores (cada uno repite los clics en su propia copia de la pagina).
 */
public class BrowserScreen extends Screen {
    private static final int BAR = 24;

    private final BlockPos pos;
    private EditBox address;
    private int x0;
    private int y0;
    private int dw;
    private int dh;
    private long lastMove;
    private boolean down;

    public BrowserScreen(BlockPos pos) {
        super(Component.translatable("gui.stagelite.browser"));
        this.pos = pos;
    }

    @Override
    protected void init() {
        String url = "";
        if (Minecraft.getInstance().level != null
                && Minecraft.getInstance().level.getBlockEntity(pos) instanceof StageLightBlockEntity be) {
            url = be.data.url;
        }
        address = new EditBox(this.font, 6, 3, this.width - 80, 18, Component.translatable("gui.stagelite.url"));
        address.setMaxLength(1024);
        address.setValue(url);
        addRenderableWidget(address);
        addRenderableWidget(Button.builder(Component.translatable("gui.stagelite.browser_go"), b -> navigate())
                .bounds(this.width - 70, 2, 30, 20).build());
        addRenderableWidget(Button.builder(Component.literal("X"), b -> onClose())
                .bounds(this.width - 36, 2, 30, 20).build());
    }

    private void navigate() {
        String t = address.getValue().trim();
        if (!t.isEmpty()) {
            ModNetwork.CHANNEL.sendToServer(new BrowserInputPacket(pos, BrowserInputPacket.NAV, 0, 0, 0, t));
        }
        setFocused(null);
        address.setFocused(false);
    }

    private void layout(int tw, int th) {
        int availW = this.width;
        int availH = this.height - BAR;
        double s = Math.min(availW / (double) tw, availH / (double) th);
        dw = (int) (tw * s);
        dh = (int) (th * s);
        x0 = (availW - dw) / 2;
        y0 = BAR + (availH - dh) / 2;
    }

    private boolean inside(double mx, double my) {
        return dw > 0 && mx >= x0 && mx < x0 + dw && my >= y0 && my < y0 + dh;
    }

    private int nx(double mx) {
        return (int) Math.max(0, Math.min(10000, (mx - x0) / dw * 10000));
    }

    private int ny(double my) {
        return (int) Math.max(0, Math.min(10000, (my - y0) / dh * 10000));
    }

    /** Aplica en mi navegador y avisa a los demas. */
    private void send(int kind, int a, int b, int c) {
        VideoScreens.applyInput(pos, kind, a, b, c);
        ModNetwork.CHANNEL.sendToServer(new BrowserInputPacket(pos, kind, a, b, c, ""));
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        g.fill(0, 0, this.width, this.height, 0xFF101014);
        int[] info = VideoScreens.browserInfo(pos);
        if (info == null) {
            g.drawCenteredString(this.font, Component.translatable("gui.stagelite.browser_wait"), this.width / 2, this.height / 2, 0xFFD060);
        } else {
            layout(info[1], info[2]);
            RenderSystem.setShader(GameRenderer::getPositionTexShader);
            RenderSystem.setShaderTexture(0, info[0]);
            RenderSystem.disableBlend();
            Matrix4f m = g.pose().last().pose();
            BufferBuilder bb = Tesselator.getInstance().getBuilder();
            bb.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
            bb.vertex(m, x0, y0, 0).uv(0f, 0f).endVertex();
            bb.vertex(m, x0, y0 + dh, 0).uv(0f, 1f).endVertex();
            bb.vertex(m, x0 + dw, y0 + dh, 0).uv(1f, 1f).endVertex();
            bb.vertex(m, x0 + dw, y0, 0).uv(1f, 0f).endVertex();
            Tesselator.getInstance().end();
            RenderSystem.enableBlend();
        }
        super.render(g, mouseX, mouseY, partial);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (super.mouseClicked(mx, my, button)) {
            return true;
        }
        if (inside(mx, my)) {
            address.setFocused(false);
            setFocused(null);
            down = true;
            send(BrowserInputPacket.DOWN, nx(mx), ny(my), button);
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (down) {
            down = false;
            send(BrowserInputPacket.UP, nx(mx), ny(my), button);
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public void mouseMoved(double mx, double my) {
        if (inside(mx, my)) {
            long now = System.currentTimeMillis();
            VideoScreens.applyInput(pos, BrowserInputPacket.MOVE, nx(mx), ny(my), 0);
            if (now - lastMove >= 100) {
                lastMove = now;
                ModNetwork.CHANNEL.sendToServer(new BrowserInputPacket(pos, BrowserInputPacket.MOVE, nx(mx), ny(my), 0, ""));
            }
        }
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (down) {
            mouseMoved(mx, my);
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double delta) {
        if (inside(mx, my)) {
            send(BrowserInputPacket.WHEEL, nx(mx), ny(my), (int) Math.round(delta * 120 * 100));
            return true;
        }
        return super.mouseScrolled(mx, my, delta);
    }

    @Override
    public boolean keyPressed(int key, int scancode, int mods) {
        if (address.isFocused()) {
            if (key == 257 || key == 335) {
                navigate();
                return true;
            }
            return super.keyPressed(key, scancode, mods);
        }
        if (key == 256) {
            onClose();
            return true;
        }
        send(BrowserInputPacket.KEY_DOWN, key, scancode, mods);
        return true;
    }

    @Override
    public boolean keyReleased(int key, int scancode, int mods) {
        if (!address.isFocused() && key != 256) {
            send(BrowserInputPacket.KEY_UP, key, scancode, mods);
            return true;
        }
        return super.keyReleased(key, scancode, mods);
    }

    @Override
    public boolean charTyped(char c, int mods) {
        if (address.isFocused()) {
            return super.charTyped(c, mods);
        }
        send(BrowserInputPacket.CHAR, c, 0, mods);
        return true;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
