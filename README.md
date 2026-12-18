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
2. Copy the `world` folder from the Mac's `crossplay-26.4/paper/` folder into this folder's `server/paper/` folder. On 26.4 the Nether and End are inside `world`. If the Mac also has `world_nether` or `world_the_end`, copy those too. Do this while the PC server is off.

Don't copy the Mac's `whitelist.json`. This one already has everyone.

## What's inside

- **Paper 26.4** runs the world. **ViaVersion** and **ViaBackwards** let older Java versions join too.
- **Velocity** is the front door. **Geyser** and **Floodgate** let Bedrock players in.
- **Grim** is the anticheat (see below).
- **Anti-xray** (built into Paper) hides ores from x-ray cheaters (see below).
- **Schappi Welcome** says "Welcome to schappi smp" when people join.
- **StreamChat** shows your YouTube and Twitch livestream chat in Minecraft chat (see below).

## Anticheat (Grim)

[Grim](https://grim.ac) checks how every player moves, hits and builds. It pulls cheaters back and cancels their hits by itself, and tells ops in chat. By default it doesn't kick anyone. Bedrock players are skipped because their movement works differently.

| Command | What it does |
|---|---|
| `/grim alerts` | turn alerts on/off for you |
| `/grim history <player>` | what they've been caught doing |
| `/grim spectate <player>` | watch them invisibly |
| `/grim reload` | reload the settings |

Settings are in `server/paper/plugins/GrimAC/` after the first start. To kick cheaters, edit `punishments.yml` there.

## Anti-xray

Paper's built-in anti-xray is on. Underground, anyone using x-ray (a hacked client or an x-ray texture pack) sees solid walls of fake ore instead of the real ores and caves. Normal players see no difference. When you mine, the blocks right around you always show what's really there.

- It works in the **Overworld below y=128** (every ore except ones high up in mountains) and in the **whole Nether** (ancient debris, gold and quartz).
- Ores already out in the open, like on a cave wall, can still be seen. Anyone walking past could see those anyway.
- It makes the world about 10% bigger to download in the Overworld and about 60% bigger in the Nether.

Settings are in `server/paper/config/paper-world-defaults.yml`. Restart the server after changing them. To turn it off, change `enabled: true` to `enabled: false`.

## Stream chat in Minecraft

While you livestream, your stream chat shows up in Minecraft chat for everyone, like `[YT] Steve: hello` or `[Twitch] Steve: hello`. Super chats, new members and subs show up too.

Anyone who doesn't want to see it can type `/streamchat off`, and `/streamchat on` brings it back.

Set it up by typing these in the **PAPER** window (no `/` there). You only do this once, because it remembers.

### Twitch (easiest, nothing to sign up for)

```
streamchat twitch YourTwitchName
```

### YouTube

YouTube needs a free **API key**. It's a password-like code that lets the server read your chat. Get one like this:

1. Go to [console.cloud.google.com](https://console.cloud.google.com) and sign in with your Google account.
2. At the top, click **Select a project**, then **New project**. Name it anything, like `stream chat`, and click **Create**.
3. In the search bar at the top, type **YouTube Data API v3**, open it and click **Enable**.
4. Click **Credentials** on the left, then **+ Create credentials**, then **API key**. Copy the key.
5. Recommended: click the key, choose **Restrict key** under *API restrictions*, tick **YouTube Data API v3**, and **Save**.

Then type these in the PAPER window, with your own key and @handle:

```
streamchat youtube-key PASTE-YOUR-KEY-HERE
streamchat youtube @YourYouTubeHandle
```

It finds your stream by itself within about 2 minutes of you going live. If it ever doesn't, give it the stream link instead: `streamchat youtube https://youtube.com/live/...`

Keep the key to yourself. It's saved on this PC only, in `server/paper/plugins/StreamChat/config.yml`, and never uploaded.

YouTube's free daily limit covers about **4 hours** of streaming a day. Twitch has no limit. Nothing is used while nobody is on the server.

### Checking it

- `streamchat status` says whether it's connected, waiting for you to go live, or what's wrong.
- `streamchat test hello` shows some pretend stream chat.
- `streamchat youtube off` or `streamchat twitch off` turns one off.

## Folders

- `server/paper`: the world and Paper's plugins
- `server/velocity`: the proxy, Geyser and Floodgate
- `source`: source code for Schappi Welcome and StreamChat
- `scripts`: what the two `.bat` files run
