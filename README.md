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

Only whitelisted people can join, so bots stay out. Already on it:

- **Java:** SchappiPlays, Bboxx, BlueFlameLava, MrWetPoo, poptartmools, AzureFlowerSlay, BjamBjamBjam, Pyromaniac_pyro
- **Bedrock:** .SchappiPlays, .BlueFlameLava29

SchappiPlays and .SchappiPlays are ops.

To add a friend (Java **or** Bedrock):

1. With the server running, your friend tries to join once. They'll get "not white-listed". That's expected.
2. Double-click **ADD TO WHITELIST.bat** and type their name. Bedrock names start with a dot, like `.Steve`.
3. In the PAPER window, type `whitelist reload`.

## Bringing your world over from the Mac

1. Stop the server on the Mac.
2. Copy `world`, `world_nether` and `world_the_end` from the Mac's `crossplay-26.4/paper/` folder into this folder's `server/paper/` folder. Do this while the PC server is off.

Don't copy the Mac's `whitelist.json`. This one already has everyone.

## What's inside

- **Paper 26.4** runs the world. **ViaVersion** and **ViaBackwards** let older Java versions join too.
- **Velocity** is the front door. **Geyser** and **Floodgate** let Bedrock players in.
- **Grim** is the anticheat (see below).
- **Schappi Welcome** says "Welcome to schappi smp" when people join.

## Anticheat (Grim)

[Grim](https://grim.ac) checks how every player moves, hits and builds. It pulls cheaters back and cancels their hits by itself, and tells ops in chat. By default it doesn't kick anyone. Bedrock players are skipped because their movement works differently.

| Command | What it does |
|---|---|
| `/grim alerts` | turn alerts on/off for you |
| `/grim history <player>` | what they've been caught doing |
| `/grim spectate <player>` | watch them invisibly |
| `/grim reload` | reload the settings |

Settings are in `server/paper/plugins/GrimAC/` after the first start. To kick cheaters, edit `punishments.yml` there.

## Folders

- `server/paper`: the world and Paper's plugins
- `server/velocity`: the proxy, Geyser and Floodgate
- `source`: source code for Schappi Welcome
- `scripts`: what the two `.bat` files run
