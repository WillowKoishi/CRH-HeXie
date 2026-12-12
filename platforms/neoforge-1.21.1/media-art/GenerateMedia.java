import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.IntBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import javax.imageio.ImageIO;

/** Build-only. Run with java GenerateMedia.java textures output. Palette index masks use source RGB. */
class GenerateMedia {
    static final int[][] SHELL = {
        {0x182844,0x244C83,0x387DC5,0x66B5E8,0xC8EEFF}, // cobalt
        {0x17354D,0x227B9D,0x35BDD0,0x79E5E6,0xD7FFFA}, // aqua
        {0x263C38,0x4B843F,0x83C650,0xC0EC86,0xF0FFD0}, // lime
        {0x352749,0x66488F,0x976ACB,0xC9A3E9,0xF4E1FF}, // grape
        {0x492A46,0xA24D79,0xDD76A3,0xF5AFCE,0xFFE4F0}, // berry
        {0x51352D,0xB56931,0xF29D47,0xFFD081,0xFFF0CB}, // tangerine
        {0x34495C,0x708CA6,0xAACBD9,0xD9EDF3,0xF8FFFF}, // glacier
        {0x242B39,0x485364,0x778696,0xACBAC7,0xE3E9EE}  // graphite
    };
    // Paper shadow, stock, highlight, ruling. Metal shadow, plate, glint.
    static final int[][] PAPER = {
        {0xd9ba93,0xfff0cb,0xfffbec,0xcbb792}, {0x88b1d5,0xd1ebff,0xf5fcff,0x94b6d4},
        {0xd29e54,0xffdf82,0xfff4bd,0xd29f4f}, {0xc9829a,0xffcbdf,0xffeff6,0xd497ad}
    };
    static final int[][] METAL = {
        {0x8396ae,0xcbd9dc,0xf9fff1}, {0x404b5b,0x667487,0xbccfe4},
        {0x996b42,0xe2bc79,0xffefb8}, {0x232536,0x394052,0x8791a0}
    };

    static BufferedImage image(int w, int h) { return new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB); }

    static int floppy(int source, int[] s, int[] p, int[] m) {
        return switch (source) {
            case 0x242a48 -> s[0];
            case 0x333f88, 0x32469b, 0x1d4075 -> s[1];
            case 0x3155b1, 0x2b5ea7 -> s[2];
            case 0x3d87d5, 0x4a7ec7 -> s[3];
            case 0x6bb9e4 -> s[4];
            case 0xd9ba93 -> p[0];
            case 0xfff1cd, 0xf7f6f0 -> p[1];
            case 0xf9f8ee -> p[2];
            case 0xc6c4bc -> p[3];
            case 0x2b7de9 -> s[1];
            case 0x96a8bf, 0x8e949c -> m[0];
            case 0xcbd9dc, 0xd2d6dc -> m[1];
            case 0xf9fff1, 0xeaecef -> m[2];
            default -> source;
        };
    }

    // Index 0 keeps the original transparent face and spectral highlights, pixel for pixel.
    static final int[][] FACE = {
        null, {0x617b99,0x97aec4,0xdae3ef,0xf9fcff},
        {0x996436,0xd39948,0xf1c978,0xfff1bc}, {0x694990,0x9868cc,0xcba5eb,0xffddfa}
    };
    static final int[][] GLINT = {
        null, {0x57efc3,0xaeff93,0x7bccff}, {0xff967d,0xffcf68,0xff8cb6}, {0x6ab6ff,0x9df5ff,0xe4f8ff}
    };

    static int disc(int source, int[] s, int x, int y, int variant) {
        int[] face = FACE[(variant >> 3) & 3], glint = GLINT[(variant >> 5) & 3];
        if (glint != null) {
            switch (source) {
                case 0xa047e8, 0xf67c6d -> { return glint[0]; }
                case 0xf66de7, 0x6df68e -> { return glint[1]; }
                case 0xf6ed6d, 0xf9f9e6 -> { return glint[2]; }
            }
        }
        // Keep the spindle, mechanism and diagonal outer case outside the disc mask.
        int dx = 2*x - 14, dy = 2*y - 14;
        int radius2 = dx*dx + dy*dy;
        if (face != null && radius2 >= 16 && radius2 <= 104) {
            switch (source) {
                case 0x284a88, 0x7996bb -> { return face[0]; }
                case 0x33a6c2, 0x3f7bba -> { return face[1]; }
                case 0x42e8e2, 0xa1d0db -> { return face[2]; }
                case 0xc2f7ea -> { return face[3]; }
            }
        }
        return switch (source) {
            case 0x1e2b5a -> s[0];
            case 0x284a88 -> s[1];
            case 0x33a6c2 -> s[2];
            case 0x3f7bba, 0x42e8e2 -> s[3];
            case 0xc2f7ea -> s[4];
            default -> source; // Diffraction glints, spindle and mechanism
        };
    }

    static void stamp(BufferedImage src, BufferedImage dst, int ox, int oy, int variant) {
        int[] s = SHELL[variant & 7], p = PAPER[(variant >> 3) & 3], m = METAL[(variant >> 5) & 3];
        for (int y=0; y<src.getHeight(); y++) for (int x=0; x<src.getWidth(); x++) {
            int rgba = src.getRGB(x,y);
            if ((rgba >>> 24) == 0) continue;
            int rgb = rgba & 0xffffff;
            dst.setRGB(ox+x,oy+y, (rgba & 0xff000000) | (variant<128 ? floppy(rgb,s,p,m) : disc(rgb,s,x,y,variant)));
        }
    }

    // Hand-aligned foreshortened floppy. Each row is a slice of the front label, plate or rim.
    static void trayFloppy(BufferedImage tray, int index, int ox, int oy) {
        int[] s = SHELL[index & 7], p = PAPER[(index >> 3) & 3], m = METAL[index >> 5];
        for (int y=0; y<18; y++) {
            int left=5-y/4, right=43+y/4;
            for (int x=left; x<=right; x++) {
                int rgb=s[2];
                if (x==left+1 || y==1) rgb=s[3];
                if (y<=6 && x>=14 && x<=34) rgb=(x>=26 && x<=29) ? s[1] : m[y==1?2:y==6?0:1];
                if (y>=8 && y<=14 && x>=9 && x<=39) {
                    rgb = y==8 ? s[1] : y==14 ? p[0] : ((y==10 || y==12) && x>11 && x<37) ? p[3] : p[1];
                }
                if (y==16) rgb=s[1];
                if (x==left || x==right || y==0 || y==17 || (y==13 && (x==5 || x==43))) rgb=s[0];
                tray.setRGB(ox+x,oy+y,0xff000000|rgb);
            }
        }
    }

    static void trayDisc(BufferedImage widgets, BufferedImage out, int style, int frame, int ox, int oy) {
        int u=frame==1 ? 194 : 140, v=frame==2 ? 156 : 134;
        int[] s=SHELL[style & 7], face=FACE[(style >> 3) & 3], glint=GLINT[(style >> 5) & 3];
        for (int y=0; y<18; y++) for (int x=0; x<50; x++) {
            int pixel=widgets.getRGB(u+x,v+y);
            if ((pixel>>>24)==0) continue;
            boolean rim = x==0 || x==49 || y==0 || y==17 ||
                    ((widgets.getRGB(u+x-1,v+y)&widgets.getRGB(u+x+1,v+y)
                    &widgets.getRGB(u+x,v+y-1)&widgets.getRGB(u+x,v+y+1))>>>24)==0;
            if (rim) pixel=0xff000000 | s[y<6?3:1];
            else if ((pixel&0xffffff)==0xe2ebf2) {
                int color = face == null ? s[y>11?2:4] : face[y>11?1:y<5?3:2];
                pixel=0xff000000 | color;
            } else if (glint != null) {
                pixel = switch (pixel & 0xffffff) {
                    case 0x7be8ff -> 0xff000000 | glint[0];
                    case 0xf3a6ff -> 0xff000000 | glint[1];
                    case 0xfff2a6 -> 0xff000000 | glint[2];
                    default -> pixel;
                };
            }
            out.setRGB(ox+x,oy+y,pixel);
        }
    }

    // Compare decoded pixels at build time so a palette or mask regression cannot silently
    // give two different choices the same sprite. Nothing here runs in the game.
    static void checkDistinct(Set<IntBuffer> seen, BufferedImage image, String asset, int index) {
        int w = image.getWidth(), h = image.getHeight();
        if (!seen.add(IntBuffer.wrap(image.getRGB(0, 0, w, h, null, 0, w)))) {
            throw new IllegalStateException("Duplicate pixels for " + asset + " " + index);
        }
    }

    static void png(Path file, BufferedImage data) throws IOException {
        Files.createDirectories(file.getParent());
        ImageIO.write(data,"png",file.toFile());
    }

    public static void main(String[] args) throws IOException {
        Path textures=Path.of(args[0]), output=Path.of(args[1],"assets/hexie");
        BufferedImage disk=ImageIO.read(textures.resolve("item/harmony_floppy.png").toFile());
        BufferedImage mo=ImageIO.read(textures.resolve("item/harmony_magneto_optical_disc.png").toFile());
        BufferedImage mac=ImageIO.read(textures.resolve("gui/builder/mac128k_widgets.png").toFile()).getSubimage(0,76,46,40);
        BufferedImage aqua=ImageIO.read(textures.resolve("gui/builder/imac_g3_widgets.png").toFile());
        BufferedImage drive=image(16*48,8*42), tray=image(16*52,32*20);
        Files.createDirectories(output.resolve("models/item/media"));
        Set<IntBuffer> discs = new HashSet<>(), frames = new HashSet<>();
        for (int i=0; i<256; i++) {
            String path = i==0 ? "harmony_floppy" : i==129 ? "harmony_magneto_optical_disc" : "media/"+i;
            BufferedImage icon=image(16,16);
            stamp(i<128?disk:mo,icon,0,0,i);
            png(output.resolve("textures/item/"+path+".png"),icon);
            if (path.startsWith("media/")) {
                Files.writeString(output.resolve("models/item/"+path+".json"),
                        "{\"parent\":\"minecraft:item/generated\",\"textures\":{\"layer0\":\"hexie:item/"+path+"\"}}\n");
            }
            if (i<128) {
                stamp(mac,drive,(i%16)*48+1,(i/16)*42+1,i);
                trayFloppy(tray,i,(i%16)*52+1,(i/16)*20+1);
            } else {
                checkDistinct(discs, icon, "disc", i);
                for (int frame=0; frame<3; frame++) {
                    int tile=128+(i-128)*3+frame;
                    int x = (tile % 16) * 52 + 1, y = (tile / 16) * 20 + 1;
                    trayDisc(aqua,tray,i-128,frame,x,y);
                    checkDistinct(frames, tray.getSubimage(x, y, 50, 18), "tray frame", tile);
                }
            }
        }
        png(output.resolve("textures/gui/builder/media_drive.png"),drive);
        png(output.resolve("textures/gui/builder/media_tray.png"),tray);
    }
}
