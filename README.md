# AI Builder (Fabric, Minecraft 1.21.11)

Type what you want. An AI designs it, and a player-looking builder walks around placing it block by block.

**Status:** this source has not yet been compiled against Minecraft or tested in game.

## 1. Build the jar
- On your PC: install JDK 25, then run `gradlew.bat build` (Windows) or `./gradlew build` (Mac/Linux) in this folder.
  The jar appears in `build/libs/`.
- Or without installing anything: upload this folder (including `.github`) to a GitHub repository,
  open the Actions tab, and download the `aibuilder` artifact when the run finishes.

## 2. Install
Put the jar and Fabric API (for 1.21.11) in your `mods` folder, with Fabric Loader installed.
Only the server (or your singleplayer game) needs it.

## 3. Test without AI
In a world with cheats on, stand on flat ground and run `/aibuild demo`.

## 4. Connect an AI
The first run creates `config/aibuilder.json`.

Anthropic (paid API key):

    "provider": "anthropic",
    "url": "https://api.anthropic.com/v1/messages",
    "model": "claude-sonnet-5-5",
    "apiKey": "YOUR_KEY"

Ollama (free, runs on your PC; designs are usually weaker with small models):

    "provider": "openai",
    "url": "http://localhost:11434/v1/chat/completions",
    "model": "THE_MODEL_YOU_PULLED",
    "apiKey": ""

Other OpenAI-compatible services work with `"provider": "openai"`.
Never share the config file while it holds your key. You can use the AIBUILDER_API_KEY environment variable instead.

Then: `/aibuild make a cozy spruce cabin with a chimney`

## Commands (operators only)
| Command | Does |
|---|---|
| `/aibuild make <text>` | Design and build |
| `/aibuild demo` | Build a small test house |
| `/aibuild stop` | Stop the builder |
| `/aibuild undo` | Remove the last build (until the server restarts) |

## Looks
`builderName`, `skin` (any Java player name), `reach` (blocks, default 4.5, `0` = unlimited), `minTicksPerBlock`, `maxTicksPerBlock` (20 ticks = 1 second).

## Limits
- Builds are at most 32x32x32 and never replace solid blocks that are already there.
- When it cannot reach a spot on foot it flies, like a creative-mode player.
- One build at a time. Builds do not resume after a restart.
- If the game crashes mid-build, remove the leftover builder with `/kill @e[type=mannequin,name=Alex]`.
- It is visibly an in-game character. Follow the rules of any server you add it to.
