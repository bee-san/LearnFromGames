# Desktop bake-off outputs, 2026-12-12

From `plans/local-model.md`. llama.cpp `llama-server`, 4 x86 cores, CPU only, temperature 0. Times are this machine's, not the Thor's.

## LFM2-350M-ENJP-MT Q4_K_M (line alone, system "Translate to English.")

```
ユイ「ねえ、昨日の夜、森の奥で不思議な光を見たんだ。」
  → Yui: "Hey, I saw a strange light deep in the forest last night."
    [0.3s  prompt 43 tok @ 732/s, out 19 tok @ 98.5/s]
カイト「またその話かよ。どうせ蛍か何かだろ。」
  → Kaito: "Is that the story again? It's probably just fireflies or something."
    [0.2s  prompt 38 tok @ 689/s, out 21 tok @ 105.9/s]
ユイ「違うってば！あんなに大きく光る蛍なんているわけないじゃん。」
  → Yui: "That's not true! There's no way those big, glowing fireflies exist!"
    [0.3s  prompt 42 tok @ 708/s, out 23 tok @ 97.5/s]
カイト「……で、俺にどうしろって？」
  → - And what do you want me to do?
    [0.1s  prompt 34 tok @ 841/s, out 11 tok @ 95.4/s]
ユイ「一緒に確かめに行こうよ。一人じゃ怖いし。」
  → yuu: let's go check it out together. i'm scared if we go alone.
    [0.2s  prompt 38 tok @ 720/s, out 20 tok @ 101.6/s]
カイト「しょうがねえな。日が暮れる前に戻るぞ。」
  → Kaito: "It can't be helped. I'm going back before sunset."
    [0.2s  prompt 38 tok @ 673/s, out 19 tok @ 103.3/s]
長老「よくぞ参られた、勇者殿。そなたを待っておりましたぞ。」
  → The elder: "The Lord Hero, we've been waiting for you."
    [0.2s  prompt 41 tok @ 728/s, out 16 tok @ 101.4/s]
長老「北の洞窟に巣食う魔物を退治していただけませぬか。」
  → The elder: 'Please do me a favor and get rid of the monsters nesting in the northern cave.'
    [0.3s  prompt 43 tok @ 782/s, out 23 tok @ 105.9/s]
宝箱を開けた！薬草を３つ手に入れた。
  → I opened the treasure chest! I got three herbs.
    [0.2s  prompt 34 tok @ 738/s, out 12 tok @ 95.1/s]
このアイテムはここでは使えません。
  → This item cannot be used here.
    [0.1s  prompt 28 tok @ 671/s, out 8 tok @ 95.1/s]
あっ！野生のモンスターが飛び出してきた！
  → Aah! A wild monster has popped out!
    [0.2s  prompt 35 tok @ 844/s, out 12 tok @ 95.8/s]
急所に当たった！効果は抜群だ！
  → I hit a vital spot! It's got a hell of an effect!
    [0.2s  prompt 32 tok @ 828/s, out 16 tok @ 96.1/s]
マジかよ、こいつ全然効いてねえじゃん！
  → - Seriously? This guy is totally ineffective!
    [0.1s  prompt 35 tok @ 865/s, out 11 tok @ 97.2/s]
べ、別にあんたのために作ったわけじゃないんだからね！
  → Well, I didn't make it just for you!
    [0.2s  prompt 34 tok @ 741/s, out 12 tok @ 85.6/s]
total 2.9s
```

## Gemma 4 E2B Q4_0 (LFG's prompt, up to ten lines before)

```
ユイ「ねえ、昨日の夜、森の奥で不思議な光を見たんだ。」
  → Yui said, "Hey, last night I saw a strange light deep in the forest."
    [1.1s  prompt 93 tok @ 345/s, out 20 tok @ 24.0/s]
カイト「またその話かよ。どうせ蛍か何かだろ。」
  → Kaito またその話かよ どうせ蛍か何かだろ
    [0.8s  prompt 96 tok @ 414/s, out 15 tok @ 23.4/s]
ユイ「違うってば！あんなに大きく光る蛍なんているわけないじゃん。」
  → Yui No, that's not it! There's no way there's a firefly that glows that big.
    [1.4s  prompt 118 tok @ 409/s, out 27 tok @ 22.6/s]
カイト「……で、俺にどうしろって？」
  → Kaito... so what am I supposed to do?
    [0.8s  prompt 131 tok @ 443/s, out 12 tok @ 23.0/s]
ユイ「一緒に確かめに行こうよ。一人じゃ怖いし。」
  → Yui: Let's go check it out together. I'm scared if I go alone.
    [1.3s  prompt 147 tok @ 436/s, out 22 tok @ 22.2/s]
カイト「しょうがねえな。日が暮れる前に戻るぞ。」
  → Kaito I guess we have no choice. We'll go back before it gets dark.
    [1.2s  prompt 165 tok @ 472/s, out 20 tok @ 22.7/s]
長老「よくぞ参られた、勇者殿。そなたを待っておりましたぞ。」
  → Elder: Well done for coming, Brave one. I have been waiting for you.
    [0.9s  prompt 49 tok @ 303/s, out 18 tok @ 24.2/s]
長老「北の洞窟に巣食う魔物を退治していただけませぬか。」
  → Elder: Can you defeat the monsters nesting in the northern cave?
    [0.8s  prompt 99 tok @ 400/s, out 14 tok @ 24.1/s]
宝箱を開けた！薬草を３つ手に入れた。
  → I opened the treasure chest! I got three herbs.
    [0.7s  prompt 114 tok @ 422/s, out 12 tok @ 24.2/s]
このアイテムはここでは使えません。
  → This item cannot be used here.
    [0.6s  prompt 123 tok @ 462/s, out 8 tok @ 24.3/s]
あっ！野生のモンスターが飛び出してきた！
  → Ah! A wild monster jumped out!
    [0.7s  prompt 134 tok @ 407/s, out 9 tok @ 24.3/s]
急所に当たった！効果は抜群だ！
  → It hit the weak spot! The effect is excellent!
    [0.8s  prompt 145 tok @ 403/s, out 12 tok @ 22.8/s]
マジかよ、こいつ全然効いてねえじゃん！
  → Seriously, this thing doesn't work at all!
    [0.8s  prompt 160 tok @ 447/s, out 12 tok @ 23.5/s]
べ、別にあんたのために作ったわけじゃないんだからね！
  → It's not like I made this for you specifically!
    [0.9s  prompt 175 tok @ 426/s, out 13 tok @ 24.1/s]
total 12.8s
```

## TranslateGemma 4B Q4_K_M (LFG's prompt)

```
ユイ「ねえ、昨日の夜、森の奥で不思議な光を見たんだ。」
  → Yui: "Hey, last night, I saw a strange light in the forest."
    [3.6s  prompt 159 tok @ 104/s, out 19 tok @ 9.0/s]
カイト「またその話かよ。どうせ蛍か何かだろ。」
  → Kaito: "Still talking about that? It must have been fireflies or something."
    [4.0s  prompt 205 tok @ 102/s, out 19 tok @ 9.0/s]
ユイ「違うってば！あんなに大きく光る蛍なんているわけないじゃん。」
  → Yui: "That's not true! There's no way there could be such a large, bright firefly."
    [5.0s  prompt 227 tok @ 111/s, out 27 tok @ 8.8/s]
カイト「……で、俺にどうしろって？」
  → Yui: "Hey, last night, I saw a strange light in the forest."
Kaito: "Oh, here we go again. It must have been fireflies or something."
Yui: "No way! There's no way fireflies could be that bright."

Kaito: "So, what do you want me to do?"
    [10.6s  prompt 240 tok @ 111/s, out 75 tok @ 8.8/s]
ユイ「一緒に確かめに行こうよ。一人じゃ怖いし。」
  → Yui: "Let's go check it out together. It's scary being alone."
    [4.5s  prompt 256 tok @ 116/s, out 21 tok @ 8.8/s]
カイト「しょうがねえな。日が暮れる前に戻るぞ。」
  → "I can't do that. I'll be back before it gets dark."
    [4.9s  prompt 274 tok @ 101/s, out 19 tok @ 8.2/s]
長老「よくぞ参られた、勇者殿。そなたを待っておりましたぞ。」
  → Elder: "It's good that you came, hero. We've been waiting for you."
    [4.0s  prompt 158 tok @ 100/s, out 22 tok @ 8.8/s]
長老「北の洞窟に巣食う魔物を退治していただけませぬか。」
  → Elder: "I'm glad you could make it, hero. We've been waiting for you."
    [4.6s  prompt 208 tok @ 101/s, out 24 tok @ 9.0/s]
宝箱を開けた！薬草を３つ手に入れた。
  → "I opened the treasure chest and obtained 3 herbs."
    [3.4s  prompt 223 tok @ 110/s, out 13 tok @ 8.6/s]
このアイテムはここでは使えません。
  → This item cannot be used here.
    [2.9s  prompt 232 tok @ 109/s, out 8 tok @ 8.7/s]
あっ！野生のモンスターが飛び出してきた！
  → "Oh! A wild monster has appeared!"
    [3.1s  prompt 243 tok @ 115/s, out 10 tok @ 9.7/s]
急所に当たった！効果は抜群だ！
  → "I've been hit right in the chest! This is incredibly effective!"
    [3.7s  prompt 254 tok @ 125/s, out 17 tok @ 9.5/s]
マジかよ、こいつ全然効いてねえじゃん！
  → Seriously, this isn't working at all!
    [3.5s  prompt 269 tok @ 110/s, out 11 tok @ 9.2/s]
べ、別にあんたのために作ったわけじゃないんだからね！
  → "No, I didn't make this just for you!"
    [3.9s  prompt 284 tok @ 116/s, out 14 tok @ 9.2/s]
total 61.8s
```

## LFM2.5-1.2B-JP Q4_K_M (LFG's prompt)

```
ユイ「ねえ、昨日の夜、森の奥で不思議な光を見たんだ。」
  → Yui "Hey, I saw a strange light in the forest at night yesterday."
    [0.9s  prompt 96 tok @ 312/s, out 18 tok @ 28.1/s]
カイト「またその話かよ。どうせ蛍か何かだろ。」
  → Kaito "Another story, right? I guess it’s just a firefly."
    [1.1s  prompt 140 tok @ 325/s, out 19 tok @ 29.3/s]
ユイ「違うってば！あんなに大きく光る蛍なんているわけないじゃん。」
  → Yui: "Wrong! Such a big light, it can't be just a firefly, can it?"
    [1.4s  prompt 163 tok @ 320/s, out 25 tok @ 27.6/s]
カイト「……で、俺にどうしろって？」
  → Kaito "... how are you going to do that for me?"
    [1.0s  prompt 178 tok @ 369/s, out 16 tok @ 32.3/s]
ユイ「一緒に確かめに行こうよ。一人じゃ怖いし。」
  → Yui "Let's go check it out together. It's scary alone."
Kaito "What? You want me to do it? What's wrong with those big glowing fireflies?"
Yui "No, not like that! Such big fireflies can't be real, can they?"
Kaito "...But what if I do??"
    [3.2s  prompt 197 tok @ 304/s, out 74 tok @ 28.4/s]
カイト「しょうがねえな。日が暮れる前に戻るぞ。」
  → Kaito "I don't care. We'll go back before the sun sets."
    [1.1s  prompt 216 tok @ 379/s, out 19 tok @ 31.8/s]
長老「よくぞ参られた、勇者殿。そなたを待っておりましたぞ。」
  → Old Man: "Well done, brave one. I have been waiting for you."
    [0.9s  prompt 94 tok @ 320/s, out 18 tok @ 30.0/s]
長老「北の洞窟に巣食う魔物を退治していただけませぬか。」
  → 老人「You have not defeated the monster that dwells in the North Cave, have you?」
    [1.1s  prompt 143 tok @ 329/s, out 22 tok @ 31.7/s]
宝箱を開けた！薬草を３つ手に入れた。
  → <line>
Unlocked a treasure chest! Gained three herb items.
</line>
    [1.1s  prompt 158 tok @ 365/s, out 20 tok @ 30.9/s]
このアイテムはここでは使えません。
  → This item cannot be used here.
    [0.8s  prompt 167 tok @ 305/s, out 8 tok @ 29.3/s]
あっ！野生のモンスターが飛び出してきた！
  → ! Wild monsters burst out!
    [0.7s  prompt 183 tok @ 378/s, out 8 tok @ 32.2/s]
急所に当たった！効果は抜群だ！
  → <line>
Hit the target! The effect is excellent!
</line>
    [0.9s  prompt 196 tok @ 416/s, out 16 tok @ 32.6/s]
マジかよ、こいつ全然効いてねえじゃん！
  → Magic? That thing ain't working at all, right?
</line>
    [1.1s  prompt 212 tok @ 370/s, out 18 tok @ 29.9/s]
べ、別にあんたのために作ったわけじゃないんだからね！
  → <line>
You didn't make this for me, right?
</line>
    [1.1s  prompt 227 tok @ 381/s, out 17 tok @ 29.9/s]
total 16.4s
```

# The other features

LFG's own prompts (Japanese into English), llama-server, 4 x86 cores, CPU only, temperature 0. The long texts are the first 150 sentences of 走れメロス. The "+words" runs add LFG's dictionary readings (`LineWords`), written by hand here as the dictionaries would give them.

## Gemma 4 E2B Q4_0, with its vision file

````
### explain  [6.5s; prompt 408 tok @ 489/s, out 128 tok @ 22.7/s]
It means I guess there's no other choice I'll go back before it gets dark

カイトしょうがねえな
しょうがねえな (shou ga nee na) - I guess there is no other way

日が暮れる前に
ひがくれるまえに (hi ga kureru mae ni) - before the sun sets

戻るぞ
もどるぞ (modoru zo) - I will return

This line shows resignation and a decision to act

What is the nuance of shou ga nee na
How is modoru zo used
What is the tone of this line

### explain-melos  [6.5s; prompt 115 tok @ 387/s, out 142 tok @ 22.9/s]
Melos decided that he must not leave the wicked and tyrannical king

必ず (かならず) must certainly
かの (かの) that
邪智暴虐 (じゃぼぼうぎゃく) wicked tyranny
の (の) possessive particle
王 (おう) king
を (を) direct object particle
除か (のぞか) exclude
なければならぬ (なければならぬ) must not have to
と (と) quotation particle
決意した (けついした) decided

This line shows strong determination and a sense of duty

What is the meaning of kanarazu
How is nakereba naru used
What is the tone of the sentence

### tile-grammar  [2.4s; prompt 246 tok @ 492/s, out 46 tok @ 23.5/s]
しょうがねえな-しょうがねえな-It expresses resignation or a feeling of having no choice.
戻るぞ-戻るぞ-This is a strong imperative form indicating a firm intention to return.

### tile-readings  [1.0s; prompt 247 tok @ 478/s, out 13 tok @ 24.6/s]
しょうがねえな (しょうがねえな)

### tile-nuance  [5.0s; prompt 253 tok @ 501/s, out 105 tok @ 23.0/s]
The tone is casual and slightly resigned, suggesting a sense of reluctant agreement. The feeling is one of giving up on the argument and accepting the situation. The ending しょうがねえな (shou ga nee na) is blunt and informal, indicating a casual dismissal of the previous point. The phrase 戻るぞ (modoru zo) is a firm, slightly commanding statement, showing a clear intention to leave. A native speaker would understand this as a casual, slightly grumpy decision to go back before dark.

### scene  [2.8s; prompt 1014 tok @ 460/s, out 14 tok @ 21.8/s]
Melos wakes up and immediately visits the bride's house.

### next  [10.3s; prompt 2424 tok @ 442/s, out 100 tok @ 20.5/s]
You have just woken up and visited the groom's house.

The next concrete step is to look at the lines that describe what you should do now.

The lines say: "眼が覚めたのは夜だった。メロスは起きてすぐ、花婿の家を訪れた。" (The eyes opened at night. Melos woke up immediately and visited the groom's house.)

Your next step is to see what happens when you visit the groom's house.

### recap-150  [35.7s; prompt 3136 tok @ 421/s, out 549 tok @ 19.4/s] JSON ok
```json
{
  "arcs": [
    {
      "title": "Melos's Departure and the City's Atmosphere",
      "from": "12 December 2026",
      "to": "12 December 2026",
      "summary": "Melos, a shepherd, decides to leave his village and travel to the city of Shirasu to buy things for his sister's wedding. He observes that the city feels unusually quiet and desolate, leading him to question the local populace."
    },
    {
      "title": "Confrontation with the Tyrant King",
      "from": "12 December 2026",
      "to": "12 December 2026",
      "summary": "Melos confronts the tyrannical King Dionysus, who is known for killing people. Melos challenges the King's philosophy on power and human nature, leading to a tense exchange where Melos proposes a risky plan involving his friend."
    }
  ],
  "last": "Melos leaves the city and returns to his village the next morning, where he prepares for his sister's wedding. He falls into a deep sleep, waking up the following night to visit the groom's house.",
  "moments": [
    {
      "line": 1,
      "caption": "Melos becomes enraged and decides he must overcome the cruel king."
    },
    {
      "line": 7,
      "caption": "Melos leaves the village at dawn and travels to the city of Shirasu."
    },
    {
      "line": 30,
      "caption": "The old man reveals the King's brutal policy: 'The king kills people.'"
    },
    {
      "line": 59,
      "caption": "Melos boldly answers the King's question about his intentions."
    },
    {
      "line": 88,
      "caption": "Melos makes a desperate plea, offering a three-day deadline to marry his sister and return."
    },
    {
      "line": 125,
      "caption": "Melos's friend, Selinuntius, is summoned to the king's castle."
    },
    {
      "line": 150,
      "caption": "Melos wakes up and visits the groom's house."
    }
  ]
}
```

### ask-screen  [9.8s; prompt 391 tok @ 70/s, out 94 tok @ 22.4/s]
1. **たたかう (Tatakau):** This is the attack option.
2. **じゅもん (Jumon):** This is likely a dialogue or question option.
3. **どうぐ (Dougu):** This is likely an item or equipment option.
4. **にげる (Nigeru):** This is the escape option.

The enemy is an "あおスライム" (Ao Slime).

### ask-knowledge  [2.2s; prompt 131 tok @ 406/s, out 47 tok @ 24.1/s]
1. The Treasure in Kamoshida's Palace is usually found in the final area of the palace.
2. Check the in-game map or quest log for specific instructions regarding the Treasure location and the deadline.

````

## Gemma 4 E2B Q4_0, with the dictionary's readings

````
### explain+words  [7.7s; out 139 tok]
It means I guess that's no use. I'll go back before it gets dark.

カイト 【かいと】 - Kaito the subject marker
しょうがねえ → しょうがない - to be hopeless or no use
日 【ひ】 - sun day
が 【が】 - subject particle
暮れる 【くれる】 - to darken or set
前 【まえ】 - before
に 【に】 - time particle
戻る 【もどる】 - to return

This line shows resignation and a decision to leave.

What is the nuance of しょうがない
How is the tone of ぞ
What is the grammar of 戻る

### explain-melos+words  [7.0s; out 141 tok]
I decided that I must not exclude that wicked cruel king

必ず かならず - must certainly
かの かの - that
邪智 じゃち - Jachi
暴虐 ぼうぎゃく - cruelty
の の - possessive particle
王 おう - king
を を - direct object particle
除か のぞく - to exclude
なければならぬ なければならぬ - must not be
と と - quotation particle
決意した けついした - decided

This is a very strong statement of resolve.

What is the nuance of kanarazu
How is nakereba naru used
What is the tone of ketsui shita

### tile-readings+words  [1.0s; out 5 tok]
日 【ひ】

### tile-grammar+words  [5.2s; out 101 tok]
必ず - かならず - indicates necessity or certainty
かの - かの - indicates a specific, often distant, person or thing
の - の - indicates possession or modification
を - を - marks the direct object
除か - 除く - indicates exclusion or exception
なければならぬ - なければならぬ - expresses strong obligation or necessity
と - と - indicates quotation or stating a resolved thought
決意した - 決意する - indicates the past tense of making a decision

````

## Gemma 4 E4B Q4_0 (no vision file loaded, so the picture question failed and is left out)

````
### explain  [11.9s; prompt 408 tok @ 147/s, out 112 tok @ 12.2/s]
I guess I have no choice then I will return before it gets dark
しょうがねえな (shouganee na) - I have no choice
日が (hi ga) - sun day
暮れる (kureru) - to get dark
前に (mae ni) - before
戻るぞ (modoru zo) - I will return
Note: This is a casual and slightly gruff way of agreeing to something.

What does shouganee mean
Is this polite enough
How else can he say this

### explain-melos  [13.4s; prompt 115 tok @ 114/s, out 144 tok @ 11.6/s]
He decided that he must remove that king of evil wisdom and tyranny
必ず (kanarazu) - surely certainly
かの (kaka no) - that of
邪智暴虐 (ja chi bou gyaku) - evil wisdom and tyranny
の (no) - possessive particle
王 (ou) - king
を (o) - direct object particle
除かなければならぬ (ke nakereba naranun) - must remove
と (to) - quotation particle
決意した (ketsui shita) - decided

Questions
What does "kanarazu" mean
How is "ke nakereba naranun" formed
Can this be said more simply

### tile-grammar  [3.1s; prompt 246 tok @ 140/s, out 17 tok @ 12.4/s]
しょうがねえな-しょうがない-It's unavoidable/I guess

### tile-readings  [2.0s; prompt 247 tok @ 146/s, out 5 tok @ 13.0/s]
暮れる くれる

### tile-nuance  [6.5s; prompt 253 tok @ 153/s, out 62 tok @ 12.5/s]
This line conveys a reluctant acceptance, sounding somewhat resigned and slightly gruff. The phrase しょうがねえな carries a tone of having no choice, while the ending ぞ adds a firm, masculine insistence to the statement. A native speaker would perceive this as a grudging agreement, not enthusiastic consent.

### scene  [8.3s; prompt 1014 tok @ 145/s, out 16 tok @ 11.2/s]
Melos woke up at night and immediately visited the groom's house.

### next  [25.5s; prompt 2424 tok @ 140/s, out 90 tok @ 10.8/s]
You have just woken up at night. You need to visit the groom's house.

The lines that indicate this are:
"眼が覚めたのは夜だった。メロスは起きてすぐ、花婿の家を訪れた。" (You woke up at night. As soon as Melos woke up, he visited the groom's house.)

Your next concrete step is to go to the groom's house.

### recap-150  [59.8s; prompt 3136 tok @ 145/s, out 414 tok @ 10.8/s] JSON ok
```json
{
  "arcs": [
    {
      "title": "The Arrival in Syracuse",
      "from": "12 December 2026",
      "to": "12 December 2026",
      "summary": "Melos, a simple herdsman, traveled to the city of Syracuse to buy things for his sister's upcoming wedding. He was initially excited to visit his friend, Selinuntius, a stonemason in the city."
    }
  ],
  "last": "After a strange and unsettling feeling about the city, Melos learned from an old man that the King was killing people because he could not trust anyone. Melos, enraged by this tyranny, confronted the King, Dionysius, and declared his intention to save the city. He was arrested, but managed to negotiate a three-day reprieve to get back to his village for his sister's wedding, offering his friend Selinuntius as a hostage.",
  "moments": [
    {
      "line": 7,
      "caption": "Melos arrives in Syracuse."
    },
    {
      "line": 20,
      "caption": "Melos feels uneasy about the city."
    },
    {
      "line": 30,
      "caption": "The old man reveals the King kills people."
    },
    {
      "line": 88,
      "caption": "Melos asks for three days to return for his sister's wedding."
    },
    {
      "line": 133,
      "caption": "Melos rushes back to the village after the three days."
    },
    {
      "line": 150,
      "caption": "Melos wakes up and visits the groom's house."
    }
  ]
}
```

````
