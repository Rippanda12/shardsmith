# Shardsmith

An in-game shard fusion planner for Hypixel SkyBlock (Fabric, Minecraft 26.2).

Pick any attribute shard and Shardsmith works out the cheapest (Bazaar) or fastest (Ironman, hunting time) way to get it: what to hunt or buy, every fusion step, and how many fusions it takes. Each step has alternatives you can swap in by hand.

## Features
- Ironman (hunting time) and Bazaar (coins, buy-order or instant-buy) modes.
- Hunter Fortune, Frog pet, Chameleon / wooden-bait exclusions, fusion time per craft.
- Shard levels for the nine rate-boosting shards, and Kuudra (Kraken) tiers with key cost.
- **Max** fills the quantity needed to max the attribute.
- With [SkyEMI](#working-with-skyemi): counts shards you own, reads /am progress, and sends the plan to EMI's recipe tree.

## Requirements
- [Fabric API](https://modrinth.com/mod/fabric-api)
- Optional: [SkyEMI](https://github.com/Rippanda12/skyemi), [PF-EMI](https://modrinth.com/mod/pf-emi), [Mod Menu](https://modrinth.com/mod/modmenu).

## Usage
- `/shardsmith [shard]` (or `/fuse`): open the planner, optionally on a shard (name, `SHARD_GROVE`, or `C1`).
- `/shardsmith options`: open with the Options drawer showing. Mod Menu's config button does the same.
- `/shardsmith reset hb|am|all`: forget tracked Hunting Box counts and/or Attribute Menu progress if they got out of sync. Open `/hb` or `/am` again to re-read them. The same buttons are in Options → Tracked data.

Settings are saved to `config/shardsmith/settings.json` (an old `config/skyshards` folder is moved there).

## Working with SkyEMI
Shardsmith runs on its own. When [SkyEMI](https://github.com/Rippanda12/skyemi) is installed it fills in item icons, owned shards, attribute progress and the reset hook, With EMI also installed, Shardsmith registers its own shard fusion recipes (`shardsmith:fusion`, cheapest pair first, alternatives in the tooltip) and the fusion plan gets a "Send to EMI" button. EMI's "+" on a fusion recipe walks you through the fusion in the Fusion Box, or opens the planner for that shard anywhere else.

## Building
Java 25. `./gradlew build` → `build/libs/shardsmith-<version>+26.2.jar`.

## Credits
The calculation engine and data come from [SkyShards](https://github.com/Campionnn/SkyShards) by Campionnn (MIT, see `LICENSE-SkyShards`); shard and rate data are downloaded from that repository at runtime. Bazaar prices come from the Hypixel API. Shardsmith is not affiliated with Hypixel or SkyShards.

## License
MIT (see `LICENSE`).
