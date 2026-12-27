# Villager Mod: design notes

Working title. "Proposed" marks suggestions that haven't been explicitly agreed.

## The problem

Minecraft feels like a hermit simulator. Nothing you build matters to anyone.
The mod should make it a "rebuild the world" simulator.

**Test for every feature:** does the player see someone's life change because of
what they built?

## Prototype: the only thing being built now

One question to answer: *do you care about these people?*

- Five named villagers, one of them a smith
- One recurring iron commitment, made to the smith
- Iron becomes golems that defend the village
- One pillager camp that grows as the village does
- Keep the promise and they hold; break it and someone can die for good

Not in the prototype: everything below.

## Decided

- **Player role** grows from stranger to neighbor to pillar to leader. Leadership
  can be unofficial, and comes from how much the village depends on you.
- **Commitments** recur. They aren't one-time favors.
- **A few villagers you know well** come first. Crowds are a later expansion.
- **Things can go wrong:** starvation, raids, zombies, people leaving in anger.
- **Villagers build for themselves** with the resources you supply, including a
  graveyard they maintain.
- **Pillagers are dynamic,** not fixed by the world seed, and get stronger as the
  village prospers.
- **Permadeath,** with totems of undying you can give to villagers.
- **Kidnapping and ransom** as another outcome of raids.
- **Experience** makes villagers better at their jobs and hard to replace. Trades
  like Mending come from skill plus luck, not luck alone.
- **Relationships and family.** If someone dies through your neglect, villagers
  resent you, especially those who were close to them.
- **Aging** is on by default, with a setting to change it.
- **Not SimCity.** Villagers handle city planning. Even as leader you delegate it
  to a planner.
- **Property.** Villagers respect yours and expect the same. Theft is a crime
  against them, just as hitting them is.

## Proposed

- Missed commitments fail gradually and visibly before disaster strikes.
- Commitments can be handed off, for example to a trained miner or a trade route.
- Prosperity brings better defenses too, so staying small isn't the best strategy.
- Limits on how bad things can get while the player is away.
- Pillager captains have reputations, so ransom is a judgment call.
- Blame depends on whether you promised, whether you knew, and how close they were.
- Knowledge passes through apprentices and books, and can be lost.
- Lifespan of about 240 Minecraft days (80 hours played), with visible old age.
- Totems stop violent deaths only. Rarely, a cured zombie villager stops aging.
- Towns grow along roads. Buildings use staged presets; graveyards and farms
  spread freely.
- Villagers never alter what the player built without asking.
- Theft matters most when someone witnesses it.

## Pending questions

- Should villagers' doors be locked, and if so, when?
  - I'm not so sure. It is enough that they can notice theft. Other villagers can freely go into other buildings, locking doors would be too disruptive.
- How should ransom, rescue and captivity play out in detail?
  - If a raid succeeds, the kidnapped villagers are placed in an underground prison, a bit like the igloo zombie, but just for captivity purposes
  - The player is given a time limit. In the theme of different temperaments for pillager leaders, it'd make sense if after time runs out, some of them kill hostages, some were bluffing and release them, and some would double down and increase the ransom under another time limit
  - Rescuing consists of wiping out the pillager camp, obviously without accidentally killing the villager with some explosive accident or similar
- What makes a villager angry enough to leave?
  - Too poor of a quality of life / consistently unfulfilled needs, _even if_ at least the village's safety is solid
  - Like the above but on a more individual level, alienated villagers. e.g. if X thinks/knows you or someone else did something, but no one supports them.
- Integration with Create: could the village ask you help them with providing power or torque in order to drive increasing demands for automation? Like a city planner, this sounds like a possible new villager role: engineer. But this is more complicated than city planning since it requires connections across multiple buildings, or at the very least connecting sources to targets without tangling the lines.
  - Workshops and building with a demand for power give you the connection point and you route it. Needs care and would probably be best if the shafts were routed underground like real life service lines in major cities, otherwise you may unintentionally enclose the village and block expansion.
