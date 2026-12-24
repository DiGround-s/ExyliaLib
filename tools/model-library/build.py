#!/usr/bin/env python3
"""Builds ExyliaLib's model library from the permissively licensed Blockbench projects listed in LIST.

  python3 tools/model-library/build.py <folder with the repositories> src/main/resources/model-library

The folder holds one directory per repository, `<owner>__<repo>`, with its .bbmodel files in it (any `/` of their
paths written `__`), as downloaded on 2026-12-24. To add a model: check its licence lets a paid plugin carry it
(CC0, MIT, Apache-2.0, CC-BY; never NC, SA, or a repository that only re-uploads somebody else's packs), add its line
to LIST, run this, and look at it in a client.

Every project is written the same way: Blockbench 4 keys, cubes and embedded textures only, one `base` bone over
everything, animations under the names the engine looks for, baked keyframes thinned, an `impact` key on every blow,
and `notice`, `greet` and `click` where the author made none. See docs/models.md, "The library"."""
import base64, copy, io, json, math, os, re, sys
from PIL import Image

BOSSES = ("MeherBenSalem__Bosses", "NAIZO / NightBeam", "Apache-2.0", "https://github.com/MeherBenSalem/Bosses")
WSEE = ("AtlasEngineCa__WorldSeedEntityEngine", "Alexander Parent (AtlasEngine)", "Apache-2.0", "https://github.com/AtlasEngineCa/WorldSeedEntityEngine")
HEIST = ("grabartley__minecraft-heistcraft", "Vitória Vedana and Graham Bartley", "MIT", "https://github.com/grabartley/minecraft-heistcraft")
GRIM = ("NavesDev__Grimoire-Knights", "NavesDev", "MIT", "https://github.com/NavesDev/Grimoire-Knights")
GEAR = ("AzulConspirator__AzulConspirator-Create-ContraptionCreatures", "AzulConspirator", "MIT", "https://github.com/AzulConspirator/AzulConspirator-Create-ContraptionCreatures")
DUCK = ("UntitledDuckDevs__UntitledDuckMod", "Okabintaro", "MIT", "https://github.com/UntitledDuckDevs/UntitledDuckMod")
KRAB = ("FrenchKrab__mc-blockbench-models", "FrenchKrab", "CC-BY-4.0", "https://github.com/FrenchKrab/mc-blockbench-models")
REDUX = ("Hallfred__minecraft-redux", "Hallfred", "CC0-1.0", "https://github.com/Hallfred/minecraft-redux")
# name: (kind, icon, source, file in it, animations to copy under another name)
LIST = {
 # bosses
 "ashen_colossus": ("boss", "MAGMA_BLOCK", BOSSES, "ashen_colossus", {"attack": "crush"}),
 "auditor": ("boss", "WRITABLE_BOOK", HEIST, "auditor_anim", {}),
 "bombard": ("boss", "TNT", WSEE, "bombard", {}),
 "burial_guardian": ("boss", "MOSSY_STONE_BRICKS", BOSSES, "burial_guardian", {"attack": "slam"}),
 "dirge_lantern": ("boss", "SOUL_LANTERN", BOSSES, "dirge_lantern", {}),
 "eclipsed_knight": ("boss", "NETHERITE_SWORD", BOSSES, "eclipsed_knight", {"attack": "combo"}),
 "forgotten_watcher": ("boss", "AMETHYST_CLUSTER", BOSSES, "forgotten_watcher", {"attack": "volley"}),
 "rusted_guardian": ("boss", "COPPER_BLOCK", BOSSES, "rusted_guardian", {"attack": "smash"}),
 "shattered_oracle": ("boss", "PINK_STAINED_GLASS", BOSSES, "shattered_oracle", {"attack": "volley"}),
 "soul_collector": ("boss", "SOUL_CAMPFIRE", BOSSES, "soul_collector", {"attack": "harvest"}),
 "soulbound_knight": ("boss", "DIAMOND_SWORD", BOSSES, "soulbound_knight", {"attack": "combo"}),
 "tollkeeper": ("boss", "BELL", WSEE, "tollkeeper", {}),
 # monsters
 "ancient_vessel": ("monster", "DECORATED_POT", BOSSES, "ancient_vessel", {"attack": "pulse"}),
 "boneguard": ("monster", "SHIELD", WSEE, "boneguard", {}),
 "catacomb_rat": ("monster", "CANDLE", BOSSES, "catacomb_rat", {}),
 "crypt_lurker": ("monster", "BONE", BOSSES, "crypt_lurker", {"attack": "bite"}),
 "ember_servitor": ("monster", "FIRE_CHARGE", BOSSES, "ember_servitor", {"attack": "shoot"}),
 "fallen_standard_bearer": ("monster", "BLUE_BANNER", BOSSES, "fallen_standard_bearer", {"attack": "sweep"}),
 "gear_diver": ("monster", "HEART_OF_THE_SEA", GEAR, "gear_diver", {}),
 "gear_knight": ("monster", "IRON_AXE", GEAR, "Gear_Knight", {}),
 "gravebound_soldier": ("monster", "WITHER_SKELETON_SKULL", BOSSES, "gravebound_soldier", {"attack": "thrust"}),
 "grave_skitter": ("monster", "COBWEB", BOSSES, "grave_skitter", {}),
 "hollow_arbalist": ("monster", "CROSSBOW", BOSSES, "hollow_arbalist", {"attack": "fire"}),
 "hollow_sentinel": ("monster", "IRON_SWORD", BOSSES, "hollow_sentinel", {"attack": "strike"}),
 "hootvalve": ("monster", "CLOCK", WSEE, "hootvalve", {}),
 "marrowhound": ("monster", "BONE_MEAL", WSEE, "marrowhound", {}),
 "memory_wraith": ("monster", "ENCHANTED_BOOK", BOSSES, "memory_wraith", {"attack": "cast", "walk": "drift"}),
 "palebow": ("monster", "BOW", WSEE, "palebow", {}),
 "relic_stalker": ("monster", "GOLDEN_SWORD", BOSSES, "relic_stalker", {"attack": "slash"}),
 "shardling": ("monster", "PINK_DYE", BOSSES, "shardling", {"attack": "shoot"}),
 "shroud": ("monster", "NETHERITE_HOE", WSEE, "shroud", {}),
 "sickleghast": ("monster", "GHAST_TEAR", BOSSES, "sickleghast", {}),
 "ticktick": ("monster", "COPPER_INGOT", WSEE, "ticktick", {}),
 # characters
 "bailiff": ("character", "IRON_CHESTPLATE", HEIST, "bailiff_anim", {}),
 "bellringer": ("character", "GOLD_NUGGET", HEIST, "bellringer_anim", {}),
 "clerk": ("character", "FEATHER", HEIST, "clerk_anim", {}),
 "lost_pilgrim": ("character", "LEATHER_HELMET", BOSSES, "lost_pilgrim", {"attack": "strike"}),
 "turnkey": ("character", "TRIPWIRE_HOOK", HEIST, "turnkey_anim", {}),
 # animals
 "crab": ("animal", "NAUTILUS_SHELL", REDUX, "Crab", {}),
 "goose": ("animal", "EGG", DUCK, "Goose", {}),
 "griffin": ("animal", "GOLDEN_APPLE", GRIM, "griffin", {}),
 "mallard": ("animal", "LILY_PAD", DUCK, "CommonMallard", {}),
 "mountain_goat": ("animal", "GOAT_HORN", KRAB, "goated", {}),
 "penguin": ("animal", "SNOWBALL", REDUX, "Penguin", {}),
 # props
 "arcane_core": ("prop", "AMETHYST_BLOCK", GRIM, "mage_tower_core", {"click": "active"}),
 "arcane_torch": ("prop", "SOUL_TORCH", GRIM, "magic_torch", {}),
 "awning": ("prop", "PINK_WOOL", WSEE, "awning", {}),
 "bench": ("prop", "WARPED_STAIRS", WSEE, "bench", {}),
 "bunting": ("prop", "STRING", WSEE, "bunting", {}),
 "cafe_table": ("prop", "CAKE", WSEE, "umbrella", {}),
 "cargo_crates": ("prop", "BARREL", WSEE, "crates", {}),
 "flower_planter": ("prop", "ALLIUM", WSEE, "planter", {}),
 "gear_sign": ("prop", "OAK_HANGING_SIGN", WSEE, "signgear", {}),
 "gondola": ("prop", "WARPED_HANGING_SIGN", WSEE, "gondola", {}),
 "grave_spikes": ("prop", "POINTED_DRIPSTONE", WSEE, "gravespike", {}),
 "great_cog": ("prop", "RAW_COPPER", WSEE, "cog", {"idle": "turn"}),
 "handcart": ("prop", "CHEST_MINECART", WSEE, "handcart", {}),
 "market_stall": ("prop", "EMERALD", WSEE, "stall", {}),
 "music_organ": ("prop", "JUKEBOX", WSEE, "musicbox", {"click": "play"}),
 "spell_altar": ("prop", "LECTERN", GRIM, "grimoire_altar", {"click": "activate"}),
 "spellbook": ("prop", "BOOK", GRIM, "grimoire", {"idle": "float", "click": "flip"}),
 "street_clock": ("prop", "COMPASS", WSEE, "clockpost", {}),
 "street_lamp": ("prop", "LANTERN", WSEE, "lamp", {}),
 "water_pump": ("prop", "WATER_BUCKET", WSEE, "pump", {"idle": "pump"}),
 "workshop": ("prop", "SMITHING_TABLE", WSEE, "workshop", {"idle": "work"}),
}
RENAME = {"hit": "hurt", "rise": "spawn", "cheer": "greet", "honk": "greet", "bite": "attack", "wave": "greet",
          "wing_flap": "greet", "dance": "click", "action": "attack", "move": "walk", "clean": "click", "sting": "attack"}
DROP = {"carried", "sleeping", "knocked_out", "dead", "pickpocketed", "windup", "draw", "choose", "summon", "altar", "vanish",
        "appear", "turn_back", "off", "clean_swim", "honk_swim", "panic_swim"}
FREE = ("free", "image", "optifine_entity", "optifine_part")
AXES = ("x", "y", "z")
SIDES = ("north", "east", "south", "west", "up", "down")


def number(v):
    try:
        return round(float(v), 3)
    except (TypeError, ValueError):
        return str(v).replace("\n", "").strip() or 0.0


def negated(v):
    return round(-v, 3) + 0.0 if isinstance(v, float) else "-(%s)" % v


def ident(n):
    return "00000000-0000-4000-8000-%012x" % n


def thin(keys, slack):
    """Drops the keys a straight line between their neighbours already gives."""
    # A baked track, a key every few hundredths, is as good as straight lines whatever its keys say.
    baked = len(keys) > 8 and (keys[-1][0] - keys[0][0]) / (len(keys) - 1) < .11
    if any((k[2] != "linear" and not baked) or any(isinstance(c, str) for c in k[1]) for k in keys):
        return keys
    keys = [[k[0], k[1], "linear"] for k in keys]
    kept, i = [keys[0]], 0
    while i < len(keys) - 1:
        j = i + 1
        while j + 1 < len(keys) and all(
                abs(keys[i][1][a] + (keys[j + 1][1][a] - keys[i][1][a]) * (keys[m][0] - keys[i][0])
                    / max(1e-6, keys[j + 1][0] - keys[i][0]) - keys[m][1][a]) <= slack
                for m in range(i + 1, j + 1) for a in range(3)):
            j += 1
        kept.append(keys[j])
        i = j
    if len(kept) == 2 and max(abs(a - b) for a, b in zip(kept[0][1], kept[1][1])) <= slack / 4:
        kept = kept[:1]
    return kept


def at(keys, t):
    if t <= keys[0][0]:
        return keys[0][1]
    for a, b in zip(keys, keys[1:]):
        if t <= b[0]:
            k = (t - a[0]) / max(1e-6, b[0] - a[0])
            return [x + (y - x) * k for x, y in zip(a[1], b[1])]
    return keys[-1][1]


def blow(tracks, length):
    """When a blow lands: the end of the fastest swing of its turning bones."""
    turns = [ch["rotation"] for ch in tracks.values() if "rotation" in ch
             and not any(isinstance(c, str) for k in ch["rotation"] for c in k[1])]
    best, when, step = 0, length * .5, .05
    for i in range(max(1, int(length * .15 / step)), int(length / step)):
        t = i * step
        speed = sum(min(200, sum(abs(a - b) for a, b in zip(at(k, t), at(k, t - step)))) for k in turns)
        if speed > best * 1.02 and t < length * .8:
            best, when = speed, t
    return round(when, 2)


PICTURES = 40


def pictures(element, images):
    """How many HD pictures the library would lay on a cube (docs/models.md, "HD faces"), and their texels."""
    count, area, sharp = 0, 0, False
    for side, face in element["faces"].items():
        if face["texture"] is None or side == "down":
            continue
        image, w, h = images[face["texture"]]
        u0, v0, u1, v1 = face["uv"]
        box = [min(u0, u1) * image.width / w, min(v0, v1) * image.height / h, max(u0, u1) * image.width / w, max(v0, v1) * image.height / h]
        across, down = max(1, round(box[2] - box[0])), max(1, round(box[3] - box[1]))
        t = [[image.getpixel((min(image.width - 1, int(box[0] + x + .5)), min(image.height - 1, int(box[1] + y + .5))))[:3]
              for x in range(across)] for y in range(down)]
        flat = [c for row in t for c in row]
        mean = [sum(c[i] for c in flat) / len(flat) for i in range(3)]
        if sum(math.dist(c, mean) > 48 for c in flat) >= 2:
            count, area = count + 1, area + across * down
        if max(across, down) > 8:
            cells = {}
            for y in range(down):
                for x in range(across):
                    cells.setdefault((x * 8 // max(8, across), y * 8 // max(8, down)), []).append(t[y][x])
            sharp |= sum(math.dist(c, [sum(k[i] for k in cell) / len(cell) for i in range(3)]) > 48
                         for cell in cells.values() for c in cell) >= 2
    return (count, area) if sharp else (0, 0)


def spare(elements, images, head):
    """Marks the cubes with the least to show `@flat` until the model is within PICTURES; its head stays sharp."""
    drawn = [(pictures(e, images), e) for e in elements]
    total = sum(p[0] for p, _ in drawn)
    for (count, area), e in sorted((d for d in drawn if d[0][0]), key=lambda d: (d[1]["uuid"] in head, d[0][1] / d[0][0])):
        if total <= PICTURES:
            break
        e["name"] += "@flat"
        total -= count


def clear(element, images):
    """How much of a cube's picture is see-through, 0 to 1."""
    seen = total = 0
    for face in element["faces"].values():
        if face["texture"] is None:
            continue
        image, w, h = images[face["texture"]]
        u0, v0, u1, v1 = face["uv"]
        box = [int(min(u0, u1) * image.width / w), int(min(v0, v1) * image.height / h),
               math.ceil(max(u0, u1) * image.width / w), math.ceil(max(v0, v1) * image.height / h)]
        if box[0] >= box[2] or box[1] >= box[3]:
            continue
        alpha = image.crop(box).getchannel("A").tobytes()
        total, seen = total + len(alpha), seen + sum(a > 127 for a in alpha)
    return 1 - seen / total if total else 0


# Cubes that are a few painted texels on a see-through sheet: with no pack they would be a solid block.
SHEETS = {"penguin": {"earPatches"}}


def shells(name, bone, elements, images):
    """Takes out the skin-layer cubes, mostly holes, that lie over another cube: with no pack they would hide it."""
    here = {c for c in bone["children"] if isinstance(c, str)}
    mine = [e for e in elements if e["uuid"] in here]
    size = lambda e: [(a - e.get("inflate", 0), b + e.get("inflate", 0)) for a, b in zip(e["from"], e["to"])]
    for e in mine:
        if e["name"] in SHEETS.get(name, ()) or clear(e, images) > .3 and any(o is not e and clear(o, images) < .3 and all(
                b[0] - a[0] < 1 and a[1] - b[1] < 1 for a, b in zip(size(o), size(e))) for o in mine):
            print("%-24s shell off: %s, %s" % (name, bone["name"], e["name"]))
            bone["children"].remove(e["uuid"])
            elements.remove(e)
    for child in bone["children"]:
        if not isinstance(child, str):
            shells(name, child, elements, images)


HANGING = {"bunting", "gear_sign"}


def raised(bone, elements, by):
    """Lifts what hangs below its anchor until it stands on the ground."""
    for e in elements:
        for corner in ("from", "to", "origin"):
            e[corner][1] = number(e[corner][1] + by)
    for child in (c for c in bone["children"] if not isinstance(c, str)):
        child["origin"][1] = number(child["origin"][1] + by)
        raised(child, [], by)


def build(name, spec, folder):
    kind, icon, (repo, author, licence, url), file, copies = spec
    found = sorted((f for f in os.listdir(os.path.join(folder, repo)) if f.split("__")[-1] == file + ".bbmodel"), key=len)
    data = json.load(open(os.path.join(folder, repo, found[0]), encoding="utf-8-sig"))
    five = int(str(data["meta"].get("format_version", "4")).split(".")[0]) >= 5
    res = data.get("resolution") or {"width": 16, "height": 16}
    own = data["meta"].get("model_format") in FREE
    count = [0]

    def fresh():
        count[0] += 1
        return ident(count[0])

    textures, sizes, images = [], [], []
    for t in data.get("textures", []):
        image = Image.open(io.BytesIO(base64.b64decode(t["source"].split(",", 1)[1]))).convert("RGBA")
        w, h = (t.get("uv_width") or res["width"], t.get("uv_height") or res["height"]) if own else (res["width"], res["height"])
        out = io.BytesIO()
        small = image.quantize(256) if image.getextrema()[3] == (255, 255) and len(image.getcolors(1 << 20) or range(999)) <= 256 else image
        small.save(out, "PNG", optimize=True)
        sizes.append((w, h))
        images.append((image, w, h))
        textures.append({"name": "%s_%d.png" % (name, len(textures)) if textures else name + ".png", "id": str(len(textures)),
                         "uuid": fresh(), "width": image.width, "height": image.height, "uv_width": w, "uv_height": h,
                         "render_mode": "default", "visible": True,
                         "source": "data:image/png;base64," + base64.b64encode(out.getvalue()).decode()})
    elements, byid = [], {e["uuid"]: e for e in data["elements"]}
    groups = {g["uuid"]: g for g in data.get("groups", [])}
    bones, names = {}, set()

    def vec(v):
        return [number(c) for c in (v or (0, 0, 0))]

    def cube(e):
        if e.get("type", "cube") != "cube" or e.get("visibility") is False or e.get("export") is False:
            return None
        faces = {}
        for side in SIDES:
            f = (e.get("faces") or {}).get(side) or {}
            t = f.get("texture")
            faces[side] = {"uv": [number(c) for c in f.get("uv", (0, 0, 0, 0))],
                           "texture": t if isinstance(t, int) and not isinstance(t, bool) and t < len(textures) else None}
            if f.get("rotation"):
                faces[side]["rotation"] = f["rotation"]
        if all(f["texture"] is None for f in faces.values()):
            return None
        out = {"name": re.split("@", e.get("name") or "cube")[0] or "cube", "box_uv": False, "rescale": False, "locked": False,
               "from": vec(e["from"]), "to": vec(e["to"]), "autouv": 0, "color": 0, "origin": vec(e.get("origin")),
               "faces": faces, "type": "cube", "uuid": fresh()}
        if any(vec(e.get("rotation"))):
            out["rotation"] = vec(e["rotation"])
        if e.get("inflate"):
            out["inflate"] = number(e["inflate"])
        elements.append(out)
        return out["uuid"]

    def walk(nodes):
        out = []
        for n in nodes:
            if isinstance(n, str):
                made = cube(byid[n]) if n in byid else None
                if made:
                    out.append(made)
                continue
            g = {**groups.get(n.get("uuid"), {}), **{k: v for k, v in n.items() if k != "children"}}
            if g.get("visibility") is False or g.get("export") is False:
                continue
            title = re.sub(r"[^a-z0-9_]+", "_", (g.get("name") or "bone").lower())
            while title in names:
                title += "_"
            names.add(title)
            bone = {"name": title, "origin": vec(g.get("origin")), "color": 0, "uuid": fresh(), "export": True,
                    "isOpen": False, "locked": False, "visibility": True, "autouv": 0}
            if any(vec(g.get("rotation"))):
                bone["rotation"] = vec(g["rotation"])
            bones[g["uuid"]] = bone
            bone["children"] = walk(n.get("children", []))
            out.append(bone)
        return out

    names.add("base")
    base = {"name": "base", "origin": [0, 0, 0], "color": 0, "uuid": fresh(), "export": True, "isOpen": True, "locked": False,
            "visibility": True, "autouv": 0}
    base["children"] = walk(data["outliner"])
    shells(name, base, elements, images)
    if name in HANGING:
        raised(base, elements, -min(e["from"][1] for e in elements))
    inside = lambda b: {c if isinstance(c, str) else u for c in b["children"] for u in ([c] if isinstance(c, str) else inside(c))}
    spare(elements, images, {u for b in bones.values() if b["name"] == "head" for u in inside(b)})

    clips = {}
    for a in data.get("animations") or []:
        title = re.sub(r"[^a-z0-9_]+", "_", a["name"].split(".")[-1].lower())
        if title in DROP:
            continue
        tracks = {}
        for uid, animator in (a.get("animators") or {}).items():
            if uid not in bones:
                continue
            channels = {}
            for k in animator.get("keyframes", []):
                c = k.get("channel")
                if c not in ("rotation", "position", "scale") or not k.get("data_points"):
                    continue
                p = k["data_points"][-1]
                v = [number(p.get(x, 1 if c == "scale" else 0)) for x in AXES]
                if five and c == "rotation":
                    v[0], v[1] = negated(v[0]), negated(v[1])
                if five and c == "position":
                    v[0] = negated(v[0])
                kind_of = k.get("interpolation", "linear")
                channels.setdefault(c, []).append([round(float(k["time"]), 3), v, kind_of if kind_of in ("linear", "catmullrom", "step") else "catmullrom"])
            for c in list(channels):
                keys = thin(sorted(channels[c], key=lambda k: k[0]), {"rotation": 1.2, "position": .1, "scale": .012}[c] / (1 if spec[2] is WSEE else 3))
                still = [1.0] * 3 if c == "scale" else [0.0] * 3
                if len(keys) == 1 and keys[0][1] == still:
                    del channels[c]
                else:
                    channels[c] = keys
            if channels:
                tracks[bones[uid]["uuid"]] = channels
        if tracks:
            loop = a.get("loop") if a.get("loop") in ("once", "loop", "hold") else "once"
            title = title if RENAME.get(title) in clips or title not in RENAME else RENAME[title]
            clips.setdefault(title, [loop, round(float(a.get("length") or 1), 3), tracks, None])
    for to, source in copies.items():
        if to not in clips and source in clips:
            clips[to] = copy.deepcopy(clips[source])
    # What the engine expects of a state, whatever the author's file said.
    for title, clip in clips.items():
        if title in ("idle", "walk", "run", "fly", "swim"):
            clip[0] = "loop"
        elif title == "death":
            clip[0] = "hold"
        elif title in ("attack", "greet", "click", "notice", "hurt", "spawn"):
            clip[0] = "once"
    base_id = base["uuid"]
    head = next((b["uuid"] for b in bones.values() if b["name"] == "head"), None)
    size = max(8.0, max((e["to"][1] for e in elements), default=16))
    line = lambda *keys: [[t, list(map(float, v)), "catmullrom"] for t, v in keys]
    if "notice" not in clips:
        t = {base_id: {"position": line((0, (0, 0, 0)), (.12, (0, size * .035, 0)), (.3, (0, 0, 0)))}}
        if head:
            t[head] = {"rotation": line((0, (0, 0, 0)), (.14, (-10, 0, 0)), (.4, (0, 0, 0)))}
        clips["notice"] = ["once", .4, t, None]
    if "greet" not in clips and head:
        clips["greet"] = ["once", 1.1, {head: {"rotation": line((0, (0, 0, 0)), (.25, (18, 0, 0)), (.5, (-4, 0, 0)),
                                                               (.75, (12, 0, 0)), (1.1, (0, 0, 0)))}}, None]
    if "click" not in clips:
        clips["click"] = ["once", .45, {base_id: {"scale": line((0, (1, 1, 1)), (.1, (1.05, .9, 1.05)), (.25, (.97, 1.06, .97)),
                                                                (.45, (1, 1, 1)))}}, None]
    owner = {b["uuid"]: b["name"] for b in list(bones.values()) + [base]}
    animations = []
    for title, (loop, length, tracks, _) in clips.items():
        length = max(length, max(k[0] for ch in tracks.values() for ks in ch.values() for k in ks))
        animators = {}
        for bone, channels in tracks.items():
            animators[bone] = {"name": owner[bone], "type": "bone", "keyframes": [
                {"channel": c, "data_points": [dict(zip(AXES, v))], "uuid": fresh(), "time": t, "color": -1, "interpolation": i}
                for c, keys in channels.items() for t, v, i in keys]}
        if loop == "once" and (title == "attack" or title in STRIKES):
            animators["effects"] = {"name": "Effects", "type": "effect", "keyframes": [
                {"channel": "timeline", "data_points": [{"script": "impact"}], "uuid": fresh(),
                 "time": blow(tracks, length), "color": -1, "interpolation": "linear"}]}
        animations.append({"uuid": fresh(), "name": title, "loop": loop, "override": False, "length": length, "snapping": 24,
                           "selected": False, "anim_time_update": "", "blend_weight": "", "start_delay": "", "loop_delay": "",
                           "animators": animators})
    model = {"meta": {"format_version": "4.10", "model_format": "free", "box_uv": False}, "name": name,
             "credit": "%s, %s, %s" % (author, licence, url), "visible_box": [1, 1, 0],
             "resolution": {"width": sizes[0][0], "height": sizes[0][1]}, "elements": elements, "outliner": [base],
             "textures": textures, "animations": animations}
    return model, {"kind": kind, "icon": icon, "author": author, "license": licence, "source": url,
                   "cubes": len(elements), "animations": sorted(clips)}


STRIKES = {"crush", "sweep", "volley", "slam", "combo", "lunge", "thrust", "strike", "bash", "slash", "smash", "pounce", "fire",
           "kick", "shoot", "cast", "harvest", "scorch", "special", "attack_smash", "riposte", "smite", "beam", "pulse", "vent"}


def main(folder, out):
    os.makedirs(out, exist_ok=True)
    index = {}
    for name, spec in LIST.items():
        try:
            model, index[name] = build(name, spec, folder)
        except Exception as wrong:
            print("!!", name, repr(wrong))
            continue
        text = json.dumps(model, separators=(",", ":"), ensure_ascii=False)
        open(os.path.join(out, name + ".bbmodel"), "w", encoding="utf-8").write(text)
        print("%-24s %3d cubes %4dK  %s" % (name, len(model["elements"]), len(text) // 1024, ",".join(a["name"] for a in model["animations"])))
    json.dump(index, open(os.path.join(out, "library.json"), "w", encoding="utf-8"), indent=1, ensure_ascii=False)
    credits(index, out)


def credits(index, out):
    lines = ["# Model library credits", "",
             "The models ExyliaLib ships were made by the authors below and are used under their licences. Each was changed:",
             "rewritten as one Blockbench project, its animations renamed to the engine's names and thinned, and small",
             "`notice`, `greet` and `click` animations and `impact` keys added. The authors do not endorse Exylia.", ""]
    for source in sorted({e["source"] for e in index.values()}):
        of = {n: e for n, e in index.items() if e["source"] == source}
        first = next(iter(of.values()))
        lines += ["## " + source.split("github.com/")[1], "", "- Author: " + first["author"], "- Licence: " + first["license"],
                  "- Source: " + source, "- Models: " + ", ".join(sorted(of)), ""]
    folder = os.path.join(os.path.dirname(os.path.abspath(__file__)), "licenses")
    for text in sorted(os.listdir(folder)):
        lines += ["---", "", "## " + text[:-4], "", "```", open(os.path.join(folder, text), encoding="utf-8").read().strip(), "```", ""]
    open(os.path.join(out, "CREDITS.md"), "w", encoding="utf-8").write("\n".join(lines))


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
