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
        if (face != null && onDisc(x,y)) {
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

    // Optical highlights are the only moving pixels on a held disc. The drive also
    // exposes the medium under each shutter. All masks are authored in item space.
    static boolean spectral(int rgb) {
        return switch (rgb) {
            case 0xa047e8, 0xf67c6d, 0xf66de7, 0x6df68e, 0xf6ed6d, 0xf9f9e6 -> true;
            default -> false;
        };
    }

    static boolean shutter(boolean mo, int rgb, int x, int y) {
        // Include the dark lip adjoining the metal. It slides away with the cover.
        if (mo && x+y == 19 && x>=8 && x<=11) return true;
        return mo ? rgb == 0x959fba || rgb == 0x595d78 || rgb == 0x343955
                  : rgb == 0x96a8bf || rgb == 0xcbd9dc || rgb == 0xf9fff1;
    }

    // Same circular boundary for the exposed ring and the part hidden by metal.
    static boolean onDisc(int x, int y) {
        int dx = x-7, dy = y-7;
        int r2 = dx*dx + dy*dy;
        return r2 >= 4 && r2 <= 26;
    }

    static int underCover(int variant, int x, int y) {
        if (variant < 128) return TRACK[0];
        int[] shell = SHELL[variant & 7];
        if (!onDisc(x,y)) {
            // Continue the curved well, then the bevel of the case up to its outline.
            return shell[switch (x+y) { case 21 -> 0; case 22 -> 3; default -> 2; }];
        }
        int rgb = switch (x+y) { case 21 -> 0x284a88; case 20 -> 0x42e8e2; default -> 0x33a6c2; };
        return disc(rgb, shell, x, y, variant);
    }

    static BufferedImage plate(BufferedImage source, int variant, boolean open) {
        boolean mo = variant >= 128;
        BufferedImage result = image(16,16);
        stamp(source, result, 0, 0, variant);
        for (int y=0; y<16; y++) for (int x=0; x<16; x++) {
            int rgb = source.getRGB(x,y) & 0xffffff;
            if (mo && spectral(rgb)) {
                int tone = (x+y)%2 == 0 ? 0x33a6c2 : 0x42e8e2;
                result.setRGB(x,y,0xff000000 | disc(tone, SHELL[variant & 7], x, y, variant));
            }
            if (open && shutter(mo,rgb,x,y)) result.setRGB(x,y,0xff000000 | underCover(variant,x,y));
        }
        return result;
    }

    static boolean rim(BufferedImage source, int x, int y) {
        if (x<=0 || y<=0 || x>=15 || y>=15) return true;
        return (source.getRGB(x,y) & source.getRGB(x-1,y) & source.getRGB(x+1,y)
                & source.getRGB(x,y-1) & source.getRGB(x,y+1)) >>> 24 == 0;
    }

    static BufferedImage cover(BufferedImage source, int variant, int step) {
        BufferedImage closed = image(16,16), result = image(16,16);
        stamp(source, closed, 0, 0, variant);
        boolean mo = variant >= 128;
        for (int y=0; y<16; y++) for (int x=0; x<16; x++) {
            if (!shutter(mo,source.getRGB(x,y)&0xffffff,x,y)) continue;
            int tx=x+(mo ? -step : step), ty=y+step;
            if (!rim(source,tx,ty)) result.setRGB(tx,ty,closed.getRGB(x,y));
        }
        return result;
    }

    // Native 16x16 coordinates, packed as 0xXY. Each row is a 36-degree step.
    // Keep two unequal fans and a fixed spindle, including at diagonal angles.
    static final int[][] FANS = {
        {0x73,0x83,0x74,0x84,0x94, 0x7a,0x6b,0x7b},
        {0x94,0xa4,0x95,0xa5,0xa6, 0x59,0x4a,0x49},
        {0xb6,0xb7,0xa6,0xa7,0xa8, 0x48,0x37,0x38},
        {0xb8,0xb9,0xa8,0xa9,0x9a, 0x46,0x35,0x36},
        {0x9a,0x9b,0x99,0x8a,0x7b, 0x55,0x53,0x54},
        {0x7b,0x6b,0x7a,0x6a,0x5a, 0x74,0x83,0x73},
        {0x5a,0x4a,0x59,0x49,0x48, 0x95,0xa4,0x94},
        {0x38,0x37,0x48,0x47,0x46, 0xa6,0xb7,0xb6},
        {0x36,0x35,0x46,0x45,0x54, 0xa8,0xb9,0xb8},
        {0x54,0x53,0x55,0x64,0x73, 0x99,0x9b,0x9a}
    };
    static final int[] TRACK = {0x20263a,0x323c54,0x52647a,0x96acc0,0x43516a,
            0x2b344b,0x20263a,0x3c4b63,0x667b95,0x353e56};

    static BufferedImage movingPixels(BufferedImage source, int glint, int frame, boolean inHand) {
        BufferedImage result = image(16,16);
        boolean mo = glint >= 0;
        if (mo) {
            for (int i=0; i<FANS[frame].length; i++) {
                int pos=FANS[frame][i], origin=FANS[0][i];
                int rgb=source.getRGB(origin>>4,origin&15)&0xffffff;
                if (!spectral(rgb)) throw new IllegalStateException("Optical highlight mask changed");
                if (inHand && shutter(true,source.getRGB(pos>>4,pos&15)&0xffffff,pos>>4,pos&15)) continue;
                result.setRGB(pos>>4,pos&15,0xff000000 | disc(rgb,SHELL[0],0,0,128+glint*32));
            }
            // Only extend the passing fan into the window. Leave all other pixels
            // transparent so every frame retains the selected disc colour underneath.
            if (!inHand) {
                switch (frame) {
                    case 3, 8 -> result.setRGB(11,10,result.getRGB(11,9));
                    case 4, 9 -> result.setRGB(10,10,result.getRGB(9,10));
                }
            }
            return result;
        }
        for (int y=0; y<16; y++) for (int x=0; x<16; x++) {
            if (!shutter(false,source.getRGB(x,y)&0xffffff,x,y)) continue;
            int phase = Math.floorMod(x+y-11-frame,10);
            result.setRGB(x,y,0xff000000 | TRACK[phase]);
        }
        return result;
    }

    static void tile(BufferedImage atlas, int index, BufferedImage src) {
        if (src.getWidth()!=16 || src.getHeight()!=16) throw new IllegalArgumentException("Expected 16x16");
        atlas.setRGB((index%16)*16,(index/16)*16,16,16,src.getRGB(0,0,16,16,null,0,16),0,16);
    }

    static void motion(Path output, BufferedImage floppy, BufferedImage mo) throws IOException {
        BufferedImage atlas=image(256,160);
        Path held=output.resolve("textures/item/disc_motion");
        for(int i=0;i<32;i++) {
            tile(atlas, i, plate(floppy,i,true));
            tile(atlas, 32+i, plate(mo,128+i,true));
            png(held.resolve("base_"+i+".png"),plate(mo,128+i,false));
        }
        Set<IntBuffer> frames=new HashSet<>();
        for(int f=0;f<10;f++) {
            BufferedImage disk=movingPixels(floppy,-1,f,false);
            tile(atlas,64+f,disk);
            checkDistinct(frames,disk,"floppy motion",f);
            for(int g=0;g<4;g++) {
                int id=g*10+f;
                BufferedImage rainbow=movingPixels(mo,g,f,false);
                tile(atlas,74+id,rainbow);
                checkDistinct(frames,rainbow,"optical motion",id);
                png(held.resolve("glint_"+id+".png"),movingPixels(mo,g,f,true));
            }
        }
        for(int step=0;step<3;step++) {
            for(int m=0;m<4;m++) tile(atlas,114+step*12+m,cover(floppy,m*32,step));
            for(int s=0;s<8;s++) tile(atlas,118+step*12+s,cover(mo,128+s,step));
        }
        for(int i=0;i<256;i++) verifyMotion(atlas,i<128?floppy:mo,i);
        png(output.resolve("textures/gui/builder/media_tray.png"),atlas);
    }

    static int pixel(BufferedImage atlas, int tile, int x, int y) {
        return atlas.getRGB((tile%16)*16+x,(tile/16)*16+y);
    }

    // Check final layered pixels, not just the separate masks. The resting frame must
    // equal the item icon, and the silhouette must stay fixed throughout the stroke.
    static void verifyMotion(BufferedImage atlas, BufferedImage source, int variant) {
        boolean mo = variant>=128;
        int accent=(variant>>5)&3;
        int base=(mo?32:0)+(variant&31);
        int rotor=mo?74+accent*10:64;
        int slider=114+(mo?4+(variant&7):accent);
        BufferedImage idle=image(16,16);
        stamp(source,idle,0,0,variant);
        Set<IntBuffer> visible=new HashSet<>();
        for (int step=0;step<3;step++) for (int f=0;f<10;f++) {
            BufferedImage composite=image(16,16);
            for (int y=0;y<16;y++) for (int x=0;x<16;x++) {
                int original=idle.getRGB(x,y);
                int moving=pixel(atlas,rotor+f,x,y);
                int cover=pixel(atlas,slider+12*step,x,y);
                int rgb=cover!=0 ? cover : moving!=0 ? moving : pixel(atlas,base,x,y);
                if (mo && moving!=0 && !onDisc(x,y))
                    throw new IllegalStateException("Reflection outside disc: "+x+","+y);
                if (((step==0 && f==0) || rim(source,x,y)) && rgb!=original)
                    throw new IllegalStateException("Icon mismatch: "+variant+" at "+x+","+y+" step "+step+" frame "+f);
                composite.setRGB(x,y,rgb);
            }
            if (step==2) checkDistinct(visible,composite,"open "+variant,f);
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
        motion(output,disk,mo);
        BufferedImage drive=image(16*48,8*42);
        Files.createDirectories(output.resolve("models/item/media"));
        Set<IntBuffer> discs = new HashSet<>();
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
            } else {
                checkDistinct(discs, icon, "disc", i);
            }
        }
        png(output.resolve("textures/gui/builder/media_drive.png"),drive);
    }
}
