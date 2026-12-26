package ancientships;

import com.google.gson.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collection;
import java.util.zip.*;

/** Zips every ship folder's model and texture into one resource pack. */
final class PackBuilder {
    static void build(Collection<ShipType> types, File out) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(out))) {
            put(zip, "pack.mcmeta", "{\"pack\":{\"description\":\"Ancient ships\",\"min_format\":[69,0],\"max_format\":[999,0]}}");
            for (ShipType t : types) {
                String ref = "ancientships:item/" + t.id;
                JsonObject model = JsonParser.parseString(Files.readString(new File(t.folder, "model.json").toPath())).getAsJsonObject();
                JsonObject textures = model.getAsJsonObject("textures");
                for (String key : textures.keySet().toArray(new String[0])) textures.addProperty(key, ref);
                // shrink the ship so it fits in an inventory slot
                JsonObject display = model.has("display") ? model.getAsJsonObject("display") : new JsonObject();
                display.add("gui", JsonParser.parseString("{\"rotation\":[30,45,0],\"scale\":[0.35,0.35,0.35]}"));
                model.add("display", display);
                put(zip, "assets/ancientships/models/item/" + t.id + ".json", model.toString());
                put(zip, "assets/ancientships/items/" + t.id + ".json",
                        "{\"model\":{\"type\":\"minecraft:model\",\"model\":\"" + ref + "\"}}");
                zip.putNextEntry(new ZipEntry("assets/ancientships/textures/item/" + t.id + ".png"));
                Files.copy(new File(t.folder, "texture.png").toPath(), zip);
            }
        }
    }

    private static void put(ZipOutputStream zip, String path, String text) throws IOException {
        zip.putNextEntry(new ZipEntry(path));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
    }
}
