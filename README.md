# MineNorns 3.4 · Dolores

[简体中文玩家指南](docs/zh_cn.md) · [Learning and development](CONTRIBUTING.md) · [Local model](jev-server/README.md)

**[Published builds](https://github.com/OedonLestrange42/MineNorns/releases)** · Minecraft Java 26.3 · Java 25

* **New instance** — import `MineNorns-3.4.0.mrpack` into a compatible launcher. It sets up Fabric Loader 0.20.1 and Fabric API. Open the instance's `MineNorns` folder for the guide and optional AI launcher.
* **Existing Fabric instance on Windows** — close the game, extract `MineNorns-3.4.0.zip` outside `mods` and double-click `Install.cmd`. Choose the instance or its `mods` folder. The installer downloads Fabric API if missing and keeps replaced mod jars in `MineNorns-backups`. **Back up your saves separately before upgrading.**
* **Manual install** — use the standalone JAR with the dependencies listed below. For optional local dialogue, run `Start-AI.cmd` from the extracted ZIP on the Windows host. The first run offers Qwen3.5-4B Q8_0 and asks before downloading.

Dolores is the sole active MineNorns character in the Overworld. Watch her choose an activity, see which observations tipped the decision, and compare the graph after she sleeps.

![Dolores comparing subjects for a sketch](docs/dolores-project.png)

Dolores chooses subjects in sight and keeps a private notebook. An unfinished study survives visitors and sleep. She may decline a request to come closer or wait. Look at the top of the graph for the current subject and observation progress. A visit only counts after she gets there and spends time looking. When she finishes, she can draw, harvest, plant or weed.

**Back up old worlds before opening them.** The server keeps one Dolores, her identity, home, named places, dialogue, story, needs and recorded player memories. It retires other MineNorns characters and clears scripts, timed trips and rituals. Retired profiles have no live entities or running minds. Restore the previous world and mod together to recover old scenes.

## Start playing

1. Use Minecraft Java Edition 26.3, Fabric Loader 0.20.1, Fabric API 0.169.0+26.3 and Java 25. Replace the previous MineNorns jar with `minenorns-3.4.0.jar` on the server and each client. Update the bridge too, keeping `work_log.py` beside `jev_server.py`, then restart it.
2. Press **N** or run `/minenorns` as world owner or operator. Open **Map** to set a safe home and mark familiar places. Use **Home** to set her travel radius (2–128 blocks). Idle wandering stays within 14 blocks.
3. Right-click or talk to her nearby. Use `/minenorns offer` with bread, an apple, a carrot or a dandelion. Check the current graph with **N** or inspect needs, learning statistics and the last location of each type of completed work within six blocks with `/minenorns mind`.
4. Keep her chunk ticking and leave an accessible bed nearby. At ticks 18000–22999 she seeks a vacant safe bed, or lies down where she is. Danger and damage can interrupt rest. Consolidation happens once per night of actual sleep. Sleeping through the whole interval as a player can skip it.

## Map places

![Sweetwater Lake on the in-game map](docs/dolores-map.png)

Scroll to zoom and drag empty terrain to pan. Click the surface control to see through roofs at your height. Scroll on the height slider to fine-tune the floor. Choose **Set home**, **+ Memory** or **+ World**, then click a safe entrance or bank in loaded terrain. Drag a pin to move it. Save with **Ctrl + S**. A world can have up to 48 world pins even before Dolores is created.

Personal places participate in everyday decisions. To share a home or a personal place, turn on **World** for the same pin. Other residents hear the name without inheriting her home or routine. For a lake, choose **Name only** or **Knows location** and add up to four activities such as sketching or fishing. A public destination competes for a visit when a current intention matches an activity or names the destination. Fishing currently leads to looking at water. There is no catch mechanic.

Dolores can discover a place herself or ask a nearby adult villager who has seen it. Ask “Where is Sweetwater Lake?” before and after she learns the way. Knowing directions and having visited are separate facts. Reset clears learned directions and keeps editor-assigned knowledge.

## Watch her change the world

![Four drawings made with the Minecraft map palette](docs/dolores-paintings.png)

* A study of flowers, trees, water or a clear view can yield a signed, locked vanilla map. Look at her feet and pick it up before it despawns. You can carry it or display it in an item frame. Each drawing varies with subject, location, time and weather. She draws at most once a day, at least 1,200 simulation ticks apart.
* Give her a clear path beside ripe wheat, carrots, potatoes or beetroots. She harvests one plant at a time, replants from its actual drops when possible, and can keep up to four spare wheat seeds to sow on empty farmland. The remaining drops stay on the ground.
* She can pull short grass immediately beside farmland and plant a dandelion you gave her on vacant grass or dirt. She has room for four flowers. No work touches containers or building blocks. Disabling mob griefing stops all block changes. Disabling block drops stops harvesting.
* Completed work and observations are stored separately. Try asking which drawing she finished, whether she replanted, or what became of your flower. The records describe what happened at the time. Players can subsequently move or remove things. A small model can still invent details during free conversation.

## Navigate and edit the canvas

Open **+ Node pool** from the graph or the editor. Add an action to create its Jev vote and initial connections. Click its name to change inputs, or choose **Remove** to retire that behavior and its connections. Press **Ctrl+S** to save. Use **Undo** before saving if you want the previous learned weights back. Adding a removed action again starts from its preset.

The pool has 13 optional behaviors and one fixed fallback. **Attack** starts disabled. It allows a melee strike against a visible hostile monster in reach and never initiates a chase. **Work** interacts with a nearby workstation. **Explore** enables field studies such as sketching and farming. An action still needs its physical prerequisites before it can compete.

**Follow** shows the strongest two options from the last evaluation, their inputs and the selected action. **All nodes** exposes the [entire graph](docs/dolores-network.png), including inactive inputs. Blue represents observations, purple Jev votes, orange learned products and green actions. Negative weights are red.

Drag the background to pan or a card to rearrange it. Scroll at the pointer to zoom. Double-click to focus, click a node or wire to inspect, and right-click to clear. Moving around a live trace holds that snapshot. Space resumes, F fits and R resets the layout. The mini-map navigates the full graph. Layout edits stay on the client. Learning and action execution stay on the server.

![Editing a connection in the game](docs/dolores-editor.png)

Click **Edit** to start a draft. Select a wire, enter a weight from −2 to 2 and click **Apply**. Drag an output port to an action for a new link. Use **Product → New product** to multiply two different observations and connect the result to an action. For example, give Rain × Exposed a positive weight toward Home. Select an existing product to change its factors or remove it.

Use Undo and Redo to compare drafts. Click **Save** or press **Ctrl+S** to submit the changes. Refresh a stale draft if an edited weight changed while you worked. Each action must keep one input. The sleep gate and final selector stay fixed. Saved weights continue to participate in learning. The client keeps layouts separately for each profile and view.

## Optional local inference

The graph can learn from game events offline. On Windows, run `jev-server\setup.ps1 -Model Qwen8` to install Qwen3.5-4B Q8_0 for dialogue and action scores. Then run `jev-server\start.ps1` and check `/minenorns jev`. The [bridge instructions](jev-server/README.md) also cover Q4_K_M and MiniCPM-V 4.7 1B with DSpark.

The game creates `config/minenorns-jev.json`. The default endpoint is `http://127.0.0.1:8765`. Setting `improvise` to false selects authored replies. Setting `enabled` to false disables inference. Restart after changes. The model can receive selected scene details, dialogue, memories and visitor names. The world can store excerpts and player IDs even offline. The canvas excludes private replay samples and conversation records.

## Build and test

Run `./gradlew build` (Windows `.\gradlew.bat build`) and `python -m unittest discover -s jev-server`. The mod is in `build/libs` and the distribution with the bridge is in `build/distributions`.

<details>
<summary>Archived 2.1 player guide and film (legacy multi-character builds only)</summary>

# MineNorns 2.1

[![Watch Westworld in Minecraft on YouTube — Dolores in the Sweetwater stable](docs/westworld.jpg)](https://youtu.be/O9JMS9IV6xA)

Create characters who can talk while they work. Write what each character wants, give them a few daily rituals and choose which visits matter to the story. They can improvise between visits, remember encounters and turn down requests. You can get started without a behavior tree.

[简体中文玩家指南](docs/zh_cn.md) · [Contributing and API](CONTRIBUTING.md) · [MIT license](LICENSE)

**[Watch Westworld in Minecraft on YouTube](https://youtu.be/O9JMS9IV6xA)** — See Sweetwater through Teddy’s eyes in a short film made with MineNorns.

## Install

Use Minecraft Java Edition **26.3**, Fabric Loader **0.20.1**, Fabric API **0.169.0+26.3** and Java **25**. Put `minenorns-2.1.0.jar` in the profile’s `mods` directory, replacing any older MineNorns jar, then restart the game. Install the mod and Fabric API on both the dedicated server and clients. Axiom is optional. Existing profiles and trees load with empty long-term memories and unnamed stops.

### Start the local model

Hosts can follow routines, make local choices and remember players offline. For improvised dialogue and model-assisted choices, run one shared service on the computer hosting the world. The [MiniCPM-V 4.7 1B target](https://huggingface.co/openbmb/MiniCPM-V-4.7-1B-gguf) verifies tokens proposed by its [DSpark draft](https://huggingface.co/openbmb/MiniCPM-V-4.7-1B-DSpark-gguf#usage-with-llamacpp). The two model files total about 910 MB. MineNorns uses text only.

On Windows x64, install Python 3.10 or later and run these commands in PowerShell from the repository root. Run setup once. Add `-Cpu` to the setup command for CPU inference. Run the smoke test with the service stopped.

```powershell
powershell -ExecutionPolicy Bypass -File jev-server\setup.ps1
powershell -ExecutionPolicy Bypass -File jev-server\smoke.ps1
powershell -ExecutionPolicy Bypass -File jev-server\start.ps1
```

Leave the last command running while you play. Use `/minenorns jev` to check the connection in game. See the [server guide](jev-server/README.md) for Linux, macOS, ports and model checks.

## Make your first NPC

1. Stand on level ground and press **N** or run `/minenorns`. The first visit opens a new character. Later, choose **+ New** from the roster.
2. In **Character**, name the host Iris and choose a gender label and skin. Drag the preview to rotate it. **Set home here** copies the block at your feet. New characters roam near home by default.
3. In **Story**, try “A curious baker who loves old recipes”, “Learn a recipe from every visitor” and “Never reveal the family recipe”. Under **Facts & dialogue**, add “Rye bread costs two emeralds a loaf.” Select **Create**.
4. Try “Iris, how much is rye bread?” in normal chat. Then say “Iris, I promise to bring flour tomorrow.” Ask “Iris, what did I promise?” after dawn or after reopening the world.
5. **Right-click** to start a conversation. **Shift + right-click** opens the editor. **Ctrl + S** saves every tab.

The single-player owner and server operators with game master permissions can edit. Rebind **Open MineNorns** under Controls if another mod uses N.

![Iris's identity, goal and boundary in Story](docs/story.png)

Try changing “curious” to “cautious”, “friendly” to “shy”, or “brave” to “timid” in a backstory. These words tune curiosity, sociability and confidence even offline. Each host keeps its own baseline traits across saves. Fatigue rises with activity and late nights, and fear can linger after an attack.

### Interrupt a conversation

Address a host by name within hearing range (12 blocks by default). To start a conversation without a name, stand within six blocks of the nearest host. You can keep walking together. The host may nod as you speak. A direct reply appears a few words at a time above your hotbar and enters your chat once it finishes.

Try asking “Iris, what do you bake?” While she is thinking or answering, send “Actually, how much is rye bread?” The follow-up goes to Iris even if someone else steps closer. The old reply stops, and the unfinished line stays out of chat history. Say “Iris, stop talking” to end an unscripted reply.

This full-duplex text interaction takes inspiration from [MiniSkydive’s interruption handling](https://github.com/MiG-NJU/MiniSkydive#method). MineNorns reads submitted Minecraft chat and game events. It does not record your microphone, screen or unfinished typing.

## Try the Sweetwater cast

When upgrading from 2.0, restart the bridge with the new `jev-server/start.ps1` and replace the jar. The same two models work. Check the connection with `/minenorns jev`. If you have the **Sweetwater - Living Hosts** save, the existing characters pick up their roles on load.

* Ask the deputy “My horse is white as snow. What should I name her, and why?” Try changing the detail. In roleplay, even a host with a **Reply** node can answer in fresh words.
* Visit the general store near X 8, Z 65. Let any previous ride finish. Stand where the rancher can see you and try “Dolores, you home” or “Dolores, can I see you home?” The model can choose `ride_home`. Let her finish speaking. She walks to the hitch, mounts, rides to the ranch, waits, rides back and dismounts. Stay close to keep the route loaded. The action needs an available horse and loaded waypoints. A request can also get a conversational response.
* Ask the bartender at the Mariposa to pour rye. Stay within six blocks. The model can choose `serve_drink`, which uses the existing bottle and a cooldown. To inspect a nearby host's current action, run `/minenorns mind`.

The system prompt contains the character's identity and a short description of optional habits. Current observations, the visitor's words, relevant memories and available actions travel separately. The model selects one available function and composes a reply. Interrupting a reply before it finishes cancels its proposed action. An existing trip can continue through a new conversation. Hosts can also choose actions and greet a nearby visitor on their own.

## Give two neighbours a life together

Put two friendly characters four blocks apart. Give Iris the goal “Bake bread for the market” and Rowan “Buy fresh bread at the bakery”. Name a nearby route stop **Bakery**, or put a furnace beside a walkable spot. Keep both characters' homes close enough for their roaming areas to overlap. No conversation script is needed.

* A neighbour can say hello, invite the other to a place or keep to themselves. The other character gets a separate turn to reply, accept or decline. Players within 16 blocks hear the conversation in chat. You can interrupt by speaking directly to a character.
* A mutual invitation becomes a saved plan. After a short pause they try to walk to the same place. A required visit, danger, a player conversation or an excursion can delay them. Trust grows when both actually arrive. A missed meeting can reduce trust. Plans expire after 24,000 simulation ticks.
* While the server ticks, two characters can talk without a player nearby. In ticking chunks they need mutual line of sight within nine blocks. When both are outside simulation, proximity is estimated from saved positions within six blocks and one block of elevation. Walls cannot be checked then. They can discuss familiar places and make plans, but walking, eating, fresh observations and arrival checks wait until Minecraft simulates them again. The mod never keeps a chunk loaded for a meeting.

### What the character notices

Every few seconds the game turns nearby blocks, entities and the weather into short observations such as “ripe crops, four blocks away, inspect the harvest”. Characters can notice workstations, books, barrels, hay, bells, rain cover, animals and hostile creatures. They can walk over to inspect a site. They leave the blocks, crops and containers untouched. The model receives descriptions and a short list of possible actions. Coordinates and pathfinding stay in Minecraft.

With the local model running, characters occasionally form a short-term aim in their own words. This aim can influence visits, conversation and invitations for about three minutes at normal speed. Their personal goals, habits, recent visits and relationships help shape these choices. An aim cannot override the game's movement limits. Without inference, traits, memories, needs and shared interests guide simpler choices and short exchanges. In scripted mode, a custom tree keeps control.

Hunger rises over simulated time. A hungry character can choose bread, an apple or a carrot. Each has a private supply of up to four portions of each food. At dawn each supply tops up to at least two. Hold a plain food item in your main hand and run `/minenorns offer` within five blocks of an awake character you can see. A successful offer consumes one item, including in creative mode. They decide when to eat.

## Design a ritual

Stand by the bakery counter, a few blocks from Iris's home. Open her editor and select **Rituals**. Choose the greeting example, or use **+ Add ritual** and write “Ask travelers about their favorite bread.” Click the time button to pick **Morning**. Select **Use my spot** to pin the counter. Click **Optional** to change it to **Must visit**, then save.

![A morning visit to a chosen spot in the Rituals editor](docs/ritual.png)

* **Optional** lets Iris take up the idea once per day or skip it. Leave **Anywhere** selected for a purpose she can pursue wherever she is. Click **Where** to cycle through home and named route stops. The ritual keeps a copy of the selected position.
* **Must visit** gives the destination priority during that period. It uses your spot if you haven't picked one. Switch the location back to **Anywhere** to clear it and return to Optional. An arrival within one block counts. An unreachable visit can be retried while the period lasts.
* **In focus** means Iris is heading there or carrying the purpose into her next few decisions. She might greet a stranger, turn to a nearby workstation or nod to a neighbour. A required visit only commits her to the place. No particular line, gesture or outcome is guaranteed. Refresh the roster to see the latest progress.

Each character can have four rituals. Morning starts at 6 am, afternoon at noon, evening at 6 pm and night at midnight. **Any time** runs from dawn to dawn. Keep destinations on safe, loaded ground within the character's roaming radius. For a scheduled character the radius is half the drift limit around the current stop. Both radii are capped at 14 blocks.

The model uses the story, recent activities, relationships and mood to decide what fits. A written boundary guides the model and it can make mistakes. The server checks time windows, travel limits and paths. Ritual text cannot issue commands, grant items or create new actions. When the model is offline, local decisions continue. In scripted mode a custom tree takes precedence over rituals.

## Advanced controls

Use **Advanced** for exact coordinates, routes, a daily trip or a behavior tree. **Back** returns to the main editor.

| Tab | What you can change |
| --- | --- |
| Home | **Save** changes the profile. **Save & move** also moves the NPC to home immediately. Set **Dead** and save to remove the actor while keeping its settings. Set **Alive** and save to revive it at home. **Delete** permanently removes the profile after confirmation. |
| Route | Choose **Determined** and add stops. Each time is a departure tick from dawn. Try a market at 1000, a river at 6000 and home at 12000. The editor sorts stops on save. Before the first departure the target is home. The optional **Place** field gives each stop a name the host can remember. |
| Trip | Enable one trip per day for a determined NPC. Set the earliest tick, optional player radius, weather, destination and stay duration. |
| Tree | Describe scenes and routines. Roleplay uses them as guidance and exposes supported actions. Scripted mode runs the tree and highlights the active node. |

**Free** characters wander close to home. Their normal wandering radius is the smaller of their tolerance or 14 blocks. Rain and rest periods narrow that range. Before wandering, they check the path as well as the destination. A stranded wanderer tries walking home first. After 200 ticks without progress it may use a safe landing near home. Explicit walks and rides can take a character farther away. Add a return leg when you author one.

**Determined** characters follow their plan. A legal journey can take them far from home. The game checks their distance from the current leg, how far they have backtracked, and whether they have stopped making progress for 200 ticks. A correction cancels navigation, clears the running tree and restores the current scheduled stop. The game checks for a safe landing next to the stop or back at home if the exact point is blocked.

### Let Iris make a detour

Give Iris a **Drift limit** of 12 and add a stop five blocks from home. Set its **Place** to “General Store” and its departure to 6000. Before noon, tell her “Iris, I’ll meet you at the General Store.” The promise makes a visit more appealing while you’re nearby. Fatigue, fear and other plans can still change her choice.

Hosts can choose named stops within 12 blocks of their position. Free hosts keep detours within their drift limit around home. Determined hosts stay within half their drift limit around the current scheduled stop. Both radii are capped at 14 blocks. Minecraft checks the destination and path in loaded terrain. The model chooses among actions the game offers. It cannot supply coordinates, execute commands or grant itself permission to change the world.

### Give a host time to notice the town

Leave a **Wait** of 80–160 ticks at an ordinary stop. A host can look up from a barrel, check a horse, greet a neighbour with a nod or watch a visitor pass. The other host may nod back. Put a trade such as “bartender”, “rancher” or “deputy” in the name or backstory to influence these choices. These gestures leave blocks and inventories alone. Speech, explicit gestures and travel take priority. Custom expressions and hat or hair details use the matching Westworld skin files. Generic skins keep their own faces.

### Author a callable routine

For a walking route, create a top-level **Sequence** of **Walk to** and **Wait** steps. It can also equip a prop. To offer a horseback outing, give a top-level sequence a **Heard chat** cue about going home or to the ranch, then add a walk to the hitch, **Mount horse**, a walk to the destination, a wait, a walk back and **Dismount**. Set the drift limit to cover the route. Descriptive cues become prompt guidance. They do not match player words directly in roleplay.

Give different walking sequences labels such as “Check the ovens” and “Visit the garden” so the model can tell them apart. Leading **At or after** and **Before** conditions limit when each route can start. The game exposes only recognized sequences. Nested conditions and unsupported actions can inform the role without turning into callable functions. For exact playback, set `improvise` to `false` in `config/minenorns-jev.json` and restart. The next examples describe that scripted mode.

To build a daily loop, put a **Priority** node at the root. Put conversations first. Below them, use a Sequence with **At or after**, **Before**, **Cooldown**, **Walk to** and **Wait**. Put a normal patrol last. The priority node checks the earlier branches again while a patrol runs. An ordinary Selector remembers its running child. Time windows use the world clock.

For a handoff, place **Listen** after a spoken line and add a **Heard chat** branch above it. Address a character by name or a unique word from their name, such as “Sheriff”. An empty Heard chat condition responds to the addressee. Explicit phrases can also cue another character nearby. With Jev offline, replies use the authored lines and favour matching words while avoiding immediate repeats.

For repeatable rides, walk to the hitch before mounting, ride back to the same fence, then dismount. A horse previously tied there can be tied again. Hosts leave player-owned horses and leads held by players alone.

A day starts at tick 0. Noon is 6000, dusk is 12000 and midnight is 18000. The clock rolls to the next day at 24000. At normal speed, 20 ticks take one second.

### Try a conditional excursion

Give a determined character an accessible home. Set **Event on**, **Earliest tick** to 0, **Player radius** to 8, **Any weather**, **Stay** to 200 and a destination ten blocks away. Save and approach. Once all conditions pass together, the NPC returns to home, walks to the destination, waits ten seconds and rejoins the current schedule. Leaving the radius does not cancel a trip. A radius of 0 disables the proximity check. Enabling **Rain only** adds a weather requirement.

Unlocking consumes that day’s trip, even if a correction interrupts it. Saving, reloading and reviving preserve the consumed day. Changing the plan restarts its behavior tree.

## Build a tree for scripted mode

![A greeting tree with a running Wait node](docs/tree.png)

To try a greeting, select **Advanced → Tree → Use example** and save. The example adds a greeting if **Facts & dialogue** is empty. Stay within eight blocks to hear it. Open **Tree** again to see the running node in gold.

Select **+ New tree** to start with a Sequence. Choose **Walk to**, enter a nearby point, then add **+ Sibling → Wait** for 60 ticks. Add **Go home**, followed by another **Wait** for 100 ticks. Save to watch the character patrol.

Click a node to edit it. **+ Child** appends inside the selected branch. **+ Sibling** inserts after it. The inspector arrows move a whole branch, and its type button changes the node. Scroll long trees with the wheel or canvas arrows. Click **Live** to jump to the running action. **Reset** restores the built-in behavior after saving.

| Nodes | What they do |
| --- | --- |
| Selector, Sequence | A selector tries alternatives in order until one succeeds. A sequence runs each step until one fails. Both remember the running child. |
| Player near, Raining, At or after, Before | Test conditions when the branch reaches them. The time tests use the daily clock. |
| Walk to, Go home | Use the mob pathfinder. Reaching the target block or an adjacent block completes the step. |
| Wait, Wander | Wait in place or wander for a duration. Wander requires Free mode. |
| Say line | Speak a numbered line to players within 16 blocks. A missing line fails the node. Speech has a 40-tick cooldown. |
| Choose (Jev) | Ask which child branch fits the scene. Add your own question and branch labels. **Whim %** allows occasional variation. Offline, the host tries branches in order, with a chance of starting elsewhere when Whim is positive. |
| Sense (Jev) | Test a statement such as “The visitor seems friendly” against **Certainty %**. The condition fails if the model is unavailable. |
| Reply (Jev) | Choose an authored line or stay silent. Offline, the host can match a recent directed message to a line using shared words. |
| Routine | Run one decision of the built-in schedule or free wandering, then reconsider the tree. |

A custom tree runs repeatedly. The built-in routine runs when the tree is empty or fails. Put **Routine** last in a Selector to make that fallback visible. Determined corrections and unlocked events take priority over custom behavior. A tree can contain 48 nodes, with five levels below the root.

Trees can also check **Heard chat** (`heard`) and **Player has item** (`player_item`), equip or toss items with **Hold item** (`hold`) and **Toss item** (`drop`, e.g. `minecraft:iron_nugget|Tin Can`), perform **Emote** (`swing`, `face`, `crouch`, `stand`, `approach`), and **Mount horse** / **Dismount** (`mount` / `dismount`) to ride along roads.

The Jev labels remain for compatibility. In scripted mode, **Heard chat**, **Listen** and **Reply (Jev)** can handle a message first. In roleplay, the host can improvise even when those nodes are present.

## What a host remembers

| Memory | What survives dawn |
| --- | --- |
| Working | Up to eight recent moments and the latest cue clear at dawn or on reload. Improvised replies to players stay in working memory. |
| Episodic | Up to 16 encounters and visits carry over. Promises and injuries take priority over small talk. |
| Relationships | Each host tracks familiarity, trust, affection and resentment for up to 24 people. A player who hurts the host may find it backs away next time. |
| Neighbours | The last words and outcome, familiarity, trust and affection for up to 12 other characters persist across saves. Each host can have one shared plan at a time. Peer requests exclude private conversations with players. |
| Reveries | Up to 24 feelings of warmth or unease fade over time. A narrative reset leaves these impressions without the names or words of the original encounters. |

English and Chinese phrase matching can retrieve a promise or a price. Roleplay supplies that information to the model as context. The small model can still misunderstand a question or invent details. Use scripted mode when wording must be exact.

### Operator controls

| Command or chat phrase | Effect |
| --- | --- |
| `/minenorns mind` | Inspect the nearest living host within six blocks. See its current aim, hunger, surroundings, latest neighbour, meeting plans, traits and feelings toward you. |
| `/minenorns reset` | Clear the nearest host’s working memory, episodes, relationships with all players and neighbours, personal aim and meeting plan. Reset fatigue and fear. Preserve reveries, provisions, hunger, profile, route and tree. |
| `freeze all motor functions` | Type in normal chat to stop hosts within hearing range for up to 400 ticks. |
| `bring yourself back online` | Type in normal chat to release nearby hosts early. |

Use `/minenorns mind` to check which host is closest before you reset its memory. Both commands have a range of six blocks. The **Reset** button on the Tree tab changes the script. Deleting the profile also removes its memories. Revival preserves long-term memory.

### Configuration and privacy

The game creates `config/minenorns-jev.json` on first launch with these defaults. Restart the game or server after editing it.

```json
{
  "enabled": true,
  "url": "http://127.0.0.1:8765",
  "timeoutMs": 3000,
  "maxInFlight": 8,
  "hearingRadius": 12,
  "improvise": true
}
```

Both flags default to `true` on existing installs. Set `improvise` to `false` for the original tree with model-assisted choices, or `enabled` to `false` for offline scripted play. If the roleplay service becomes unavailable during play, movement and memory continue, but a model reply and its proposed action cannot be delivered.

Normal Minecraft chat is visible to other players. A host can save excerpts of directed messages, player names and IDs in the world, even with inference disabled. The dashboard omits these private records. For each model request, the server selects a small set of relevant facts. A chat cue needs only the latest message, while a reply may include the host’s role, nearby details and a few memories involving the speaker. Keep the service on loopback. Changing `url` sends this context to the configured endpoint.

## Skins and world limits

* Cycle through **steve**, **alex**, **ari**, **efe**, **kai**, **makena**, **noor**, **sunny**, and **zuri**, or enter `@Name` for someone currently online. Gender is an independent profile label.
* For your own player-format PNG, put it in an enabled resource pack under `assets/mypack/textures/entity/iris.png` and enter `mypack:textures/entity/iris.png`. Include `/slim/` in the texture path for slim arms. Share the pack with other players. A missing skin falls back to Steve.
* The roster holds 32 profiles per dimension and a route holds 32 stops. Unloaded NPCs remain on the roster. Movement and AI run in ticking chunks. Keep stops on walkable terrain, at least two blocks apart. MineNorns never force-loads a distant destination. Use **Save & move** with a loaded, clear home to recover an inaccessible NPC.
* The dashboard leaves the world running. **Refresh** on the roster fetches current positions. If another operator has changed an NPC since you opened the editor, the server rejects the stale edit.

## Build from source

Use a Java 25 JDK. Run `./gradlew build` on Linux or macOS, or `.\gradlew.bat build` in Windows PowerShell. This runs the tests and builds the mod under `build/libs/`. Use the jar without the `-sources` suffix. Start an isolated development client with `./gradlew runClient`.

MineNorns is an independent community mod. Minecraft and its assets belong to their respective owners.

</details>
