# SCHAPPI SMP server

Minecraft **26.4** server for a Windows PC. **Java and Bedrock** players (phones too) can join the same world.

## Start it

1. On this page, click the green **Code** button, then **Download ZIP**.
2. Right-click the ZIP, choose **Extract All**, then click **Extract**. (Don't run it from inside the ZIP.)
3. In the new folder, double-click **START SERVER.bat**.
   - If Windows says *"Windows protected your PC"*, click **More info**, then **Run anyway**.
   - **First time only:** it downloads Java by itself and asks you to agree to the [Minecraft EULA](https://aka.ms/MinecraftEULA) (type `YES`).
   - If Windows Firewall asks about Java, click **Allow**.
4. Two windows open: **PAPER** (the world) and **VELOCITY** (the front door). When the launcher says **SERVER IS UP!**, it also shows the address to join with.

The very first start takes a few minutes because it downloads Minecraft and makes the world. After that, it's quick.

## Stop it

Type `stop` in the **PAPER** window, then `end` in the **VELOCITY** window.

## Joining

| Who | Address |
|---|---|
| You, on this PC (Java) | `localhost` |
| Same Wi-Fi | the PC's address the launcher shows (like `192.168.1.23`) |
| Anywhere else | the public address the launcher shows |

Bedrock uses the same address with port **19132**.

**For friends outside your Wi-Fi**, your router has to send these ports to this PC (the launcher shows its address):

- **25565 TCP** (Java)
- **19132 UDP** (Bedrock)

If you forwarded them to the Mac before, change them to this PC, and turn the Mac server off.

## Whitelist

Only whitelisted people can join, so bots stay out. **SchappiPlays** (Java) and **.SchappiPlays** (Bedrock) are already on it and are ops.

To add a friend (Java **or** Bedrock):

1. With the server running, your friend tries to join once. They'll get "not white-listed". That's expected.
2. Double-click **ADD TO WHITELIST.bat** and type their name. Bedrock names start with a dot, like `.Steve`.
3. In the PAPER window, type `whitelist reload`.

## Bringing your world over from the Mac

1. Stop the server on the Mac.
2. Copy `world`, `world_nether` and `world_the_end` from the Mac's `crossplay-26.4/paper/` folder into this folder's `server/paper/` folder. Do this while the PC server is off.
3. Want the same whitelist and ops too? Copy `whitelist.json` and `ops.json` the same way.

## What's inside

- **Paper 26.4** runs the world. **ViaVersion** and **ViaBackwards** let older Java versions join too.
- **Velocity** is the front door. **Geyser** and **Floodgate** let Bedrock players in.
- **Idiocy AntiCheat** is our own anticheat (see below).
- **Schappi Welcome** says "Welcome to schappi smp" when people join.
- **UNHOLY PACK** is offered to Java players when they join, and they can say no. It has grass stairs, PhoenixSC-style wool stairs, the old bats and the Aussie flag soulshale.

## Idiocy AntiCheat

It catches Fly, Speed, NoFall, Timer, Reach, KillAura (hitting things you aren't looking at, or through walls), AutoClicker, Scaffold, FastPlace, Nuker and BadPackets. Cheats are undone (teleported back, hit cancelled, block cancelled), and people who keep cheating get kicked. Bedrock players are skipped because their movement works differently.

Ops see alerts in chat. Commands:

| Command | What it does |
|---|---|
| `/idiocy alerts` | turn alerts on/off for you |
| `/idiocy info <player>` | their violation levels |
| `/idiocy reset <player>` | clear their violations |
| `/idiocy exempt <player>` | stop checking them until they rejoin |
| `/idiocy reload` | reload the config |

Settings (kick or ban, how strict each check is) are in `server/paper/plugins/IdiocyAntiCheat/config.yml` after the first start. Every flag is also written to `violations.log` in that folder.

## Folders

- `server/paper`: the world and Paper's plugins
- `server/velocity`: the proxy, Geyser and Floodgate
- `unholy-pack`: the resource pack
- `source`: source code for Idiocy AntiCheat and Schappi Welcome
- `scripts`: what the two `.bat` files run
