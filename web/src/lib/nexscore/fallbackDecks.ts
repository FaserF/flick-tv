// SPDX-License-Identifier: GPL-3.0-only
import type { PartyDeckId, PartyDeckPayload } from "./types";

export const FALLBACK_DECKS: Record<PartyDeckId, PartyDeckPayload> = {
  sipdeck: {
    deck: "sipdeck",
    adultOnly: true,
    ttsReady: true,
    hydration: {
      id: "hydration",
      emoji: "💧",
      en: "Stay Hydrated! Everyone drinks a big glass of water.",
      de: "Hydratisieren! Alle trinken ein großes Glas Wasser.",
    },
    cards: [
      {
        id: "sd-fb-1", category: "WARM_UP", emoji: "🔵", sips: 2, minPlayers: 2, twoPlayerSafe: true, isVirus: false, adultOnly: true, ttsReady: true, tags: ["dares"],
        en: "{0}, name three blue things around you. Fail? Take 2 sips.",
        de: "{0}, nenne drei blaue Dinge in deiner Nähe. Fail? 2 Schlücke.",
      },
      {
        id: "sd-fb-2", category: "WILD_CARDS", emoji: "🏴‍☠️", sips: 3, minPlayers: 2, twoPlayerSafe: true, isVirus: true, adultOnly: true, ttsReady: true, tags: ["social", "dares"],
        en: "{0} must speak like a pirate for 3 rounds or take 3 sips.",
        de: "{0} muss 3 Runden wie ein Pirat sprechen oder 3 Schlücke trinken.",
      },
      {
        id: "sd-fb-3", category: "WARM_UP", emoji: "🌊", sips: 1, minPlayers: 3, twoPlayerSafe: false, isVirus: false, adultOnly: true, ttsReady: true, tags: ["social", "physical"],
        en: "Waterfall! {0} starts, everyone follows until {1} stops.",
        de: "Wasserfall! {0} startet, alle folgen bis {1} stoppt.",
      },
    ],
  },
  buzztap: {
    deck: "buzztap",
    adultOnly: true,
    ttsReady: true,
    cards: [
      {
        id: "bt-fb-1", category: "WARMUP", emoji: "📱", sips: 2, minPlayers: 2, twoPlayerSafe: true, adultOnly: true, ttsReady: true, tags: ["social"],
        en: "{0}, show the last photo you saved. Embarrassing? 2 sips.",
        de: "{0}, zeige dein zuletzt gespeichertes Foto. Peinlich? 2 Schlücke.",
      },
      {
        id: "bt-fb-2", category: "PARTY", emoji: "💃", sips: 3, minPlayers: 2, twoPlayerSafe: true, adultOnly: true, ttsReady: true, tags: ["physical"],
        en: "{0}, show your best dance move with {1}. Nobody joins? 3 sips.",
        de: "{0}, zeig deinen besten Tanzmove mit {1}. Niemand macht mit? 3 Schlücke.",
      },
    ],
  },
  factquest: {
    deck: "factquest",
    adultOnly: false,
    ttsReady: true,
    cards: [
      {
        id: "fq-fb-1", category: "RANDOM_FACTS", emoji: "🍯", ttsReady: true, tags: ["science"],
        sourceUrl: "https://www.nationalgeographic.com/animals/article/honey-never-spoils",
        en: "Honey never spoils.", de: "Honig verdirbt nie.",
        explanationEn: "Archaeologists found 3,000-year-old honey in Egyptian tombs that was still edible.",
        explanationDe: "Archäologen fanden 3.000 Jahre alten Honig in ägyptischen Gräbern, der noch essbar war.",
      },
      {
        id: "fq-fb-2", category: "SPACE", emoji: "🪐", ttsReady: true, tags: ["space"],
        sourceUrl: "https://www.nasa.gov/solar-system/planets/venus/",
        en: "A day on Venus is longer than a year on Venus.", de: "Ein Tag auf der Venus ist länger als ein Jahr auf der Venus.",
        explanationEn: "Venus takes 243 Earth days to rotate once and 225 Earth days to orbit the Sun.",
        explanationDe: "Die Venus braucht 243 Erdtage für eine Drehung und 225 Tage für einen Umlauf.",
      },
    ],
  },
  wayquest: {
    deck: "wayquest",
    adultOnly: false,
    ttsReady: true,
    cards: [
      {
        id: "wq-fb-1", category: "DEEP_TALKS", emoji: "🧭", minPlayers: 1, ttsReady: true, tags: ["reflection"],
        en: "If you could go back in time, which moment would you relive?",
        de: "Wenn du in der Zeit zurückreisen könntest, welchen Moment würdest du noch mal erleben?",
      },
      {
        id: "wq-fb-2", category: "ROAD_CHALLENGES", emoji: "🚗", minPlayers: 1, ttsReady: true, tags: ["travel"],
        en: "First one to spot a yellow car picks the next song!",
        de: "Wer zuerst ein gelbes Auto sieht, darf das nächste Lied wählen!",
      },
    ],
  },
};
