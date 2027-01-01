"use strict";

const Overrides = require("../../world/RewardOverrides");

const POOL = "pets:separate";
const SOURCES = [
  ["cox-olmlet", "Olmlet · Chambers of Xeric", "1 in 53 after an eligible unique"],
  ["tob-lil-zik-normal", "Lil’ Zik · Theatre of Blood Normal", "1 in 650 before personal standing"],
  ["tob-lil-zik-hard", "Lil’ Zik · Theatre of Blood Hard", "1 in 500 before personal standing"],
  ["toa-guardian", "Tumeken’s guardian · Tombs of Amascut", "Scales with points and raid level"],
  ["bloodhound", "Bloodhound · master clue casket", "Original master casket tertiary chance"],
  ["yama-contract", "Yami · Yama contracts", "Depends on the eligible contract"],
  ["maggot-king-egg", "Maggot King pet · hatched eggs", "Depends on the egg"],
  ["jad-cape", "TzRek-Jad · fire cape exchange", "Original cape exchange chance"],
  ["inferno-cape", "Jal-Nib-Rek · infernal cape exchange", "Original cape exchange chance"],
  ["colosseum-quiver", "Smol heredit · quiver exchange", "Original quiver exchange chance"],
  ["barbarian-high-gamble", "Penance Queen · high gamble", "Original high gamble chance"],
  ["soul-wars-spoils", "Lil’ creator · Spoils of War", "Original spoils chance"],
];

function rate(id, probability) {
  return probability >= 1 ? 1 : Math.min(1, Overrides.scale(POOL, id, "chance", probability));
}

function catalog() {
  return {
    id: POOL, label: "Independently rolled pets",
    description: "The multiplier applies after the source calculates its chance. Its requirements and pity progression still apply.",
    rows: SOURCES.map(([id, label, base]) => ({ id, label, base, defaults: { chance: 1 } })),
  };
}

module.exports = { rate, catalog };
