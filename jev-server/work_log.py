"""Translate server-confirmed actions into the resident's own words.

Do not infer a change from a conversation, a plan or the contents of a field.
The wire format contains no visitor-supplied words or absolute coordinates.
"""
from __future__ import annotations

import json
import re
from dataclasses import dataclass


TITLES = {"landscape": "远山的风", "trees": "树下", "water": "水光", "flowers": "花影"}
SCENES = {"landscape": ("远山下有间小屋，一条弯弯的小路通到门前", "a winding path to a cottage beneath distant mountains"),
          "trees": ("两棵树把山脚的小屋框在了中间", "a little cottage framed by two trees"),
          "flowers": ("近处开满了花，远处是山和小屋", "flowers in front of a mountain cottage"),
          "water": ("山脚的小屋临着一片水，水面上有倒影", "reflections on the water by a hillside cottage")}
CROPS = {"wheat": "小麦", "carrots": "胡萝卜", "potatoes": "马铃薯", "beetroots": "甜菜"}
MATERIAL = {"PAINT": TITLES, "REAP": CROPS, "PLANT": {"dandelion": "蒲公英"},
            "SOW": {"wheat": "小麦"}, "CLEAR": {"short_grass": "短草"}}
BEARINGS = {"N": "北", "NE": "东北", "E": "东", "SE": "东南", "S": "南", "SW": "西南", "W": "西", "NW": "西北"}
TOPICS = {
    "PAINT": r"画|速写|写生|作品|图名|paint|draw|drew|sketch|picture|canvas",
    "REAP": r"收[了获割成过完麦菜]|割[了完过麦]|庄稼|作物|麦子|小麦|补种|马铃薯|土豆|甜菜|胡萝卜|harvest|reap|replant|wheat|crop",
    "SOW": r"播[了过下好完]?(?:种|小?麦)|播了|下种|空地|空着?的?耕地|种子|sow|sown|seed",
    "PLANT": r"蒲公英|[栽种].{0,4}花|花.{0,4}[栽种]|dandelion|plant.*flower",
    "CLEAR": r"除草|拔草|清理|短草|割草|杂草|破坏|打掉|拆|砍|grass|weed|break|broke|destroy",
}


@dataclass(frozen=True)
class Work:
    kind: str
    days: int
    item: str
    count: int
    replanted: bool
    side: str
    total: int

    def describe(self, zh, where=False):
        when = {0: "今天", 1: "昨天"}.get(self.days, "前些时候") if zh else {
            0: "Today", 1: "Yesterday"}.get(self.days, "Earlier")
        bearing = BEARINGS.get(self.side)
        if zh:
            place = "在家附近" if not bearing else f"在家{bearing}边"
            token = MATERIAL[self.kind][self.item]
            action = {
                "PAINT": f"画完了《{token}》",
                "REAP": f"收了{self.count}份{token}" + ("，又在原处补了种" if self.replanted else "，没能补种"),
                "PLANT": "栽下了一朵蒲公英", "CLEAR": "拔掉了田边的一丛短草", "SOW": "在空着的耕地上播了小麦",
            }[self.kind]
            if self.kind == "PAINT" and where:
                return f"我{when}把《{token}》留{place}了，不知道现在还在不在。"
            if self.kind == "REAP" and self.total > self.count:
                if where:
                    return f"上回我{place}{action}。"
                return f"{when}最后一次{action}。"
            return f"{when}我{place if where else ''}{action}。"
        place = f" {self.side} of home" if bearing else " near home"
        action = {
            "PAINT": f"finished my painting 《{TITLES.get(self.item)}》" + (" and left it there" if where else ""),
            "REAP": f"harvested {self.count} {self.item}" + (" and replanted the spot" if self.replanted else " without replanting"),
            "PLANT": "planted a dandelion", "CLEAR": "pulled a clump of short grass by the field",
            "SOW": "sowed wheat in an empty patch of farmland",
        }[self.kind]
        return f"{when} I {action}{place if where else ''}."


def decode(value):
    entries = []
    if not value.startswith("v1|"):
        return entries
    for raw in value[3:].split("|")[:8]:
        m = re.fullmatch(r"([A-Z]+),(-1|\d{1,2}),([a-z_]+),(\d{1,2}),([01]),([A-Z]{1,2}),(\d{1,6})", raw)
        if not m:
            continue
        kind, days, item, count, replanted, side, total = m.groups()
        if item not in MATERIAL.get(kind, {}) or side not in (*BEARINGS, "H"):
            continue
        if not 1 <= int(count) <= min(64, int(total)) or kind != "REAP" and (count != "1" or replanted != "0"):
            continue
        entries.append(Work(kind, int(days), item, int(count), replanted == "1", side, int(total)))
    return entries


def topic(text):
    return [key for key, pattern in TOPICS.items() if re.search(pattern, text, re.I)]


def recall(entries, message, last, zh, flower="", pick=None):
    """Select the latest matching outcomes, keeping new intentions separate."""
    planting = re.search(r"[种栽].{0,5}(?:花|蒲公英|下|了|哪|没)|(?:花|蒲公英).{0,6}[种栽]|plant(?:ed)?.*(?:flower|dandelion)|(?:flower|dandelion).*plant", message, re.I)
    if planting and re.search(r"我.{0,5}[给送]|我的(?:[这那一]朵)?(?:花|蒲公英)|my (?:flower|dandelion)|i gave", message, re.I):
        if flower == "waiting":
            return ("你给我的蒲公英还在我这儿，我还没种下去。" if zh else "I still have your dandelion. I haven't planted it yet."), []
        own = decode(flower.removeprefix("waiting+"))
        if own and own[0].kind == "PLANT":
            note = own[0].describe(zh, True).replace("一朵蒲公英", "你送的蒲公英").replace("a dandelion", "your dandelion")
            if flower.startswith("waiting+"):
                return (note.replace("你送的蒲公英", "你送的一朵蒲公英") + "还有没种下的。" if zh else
                        note.replace("your dandelion", "one of your dandelions") + " I still have more to plant."), []
            return note, own
        return ("我没把握那朵花是你给我的。" if zh else "I can't be sure that flower came from you."), []
    if re.search(r"(?:你|谁).{0,10}(?:拆|砍|挖|炸|破坏.{0,8}(?:墙|房|木|箱))|"
                 r"\byou.{0,12}\b(?:chop|demolish|dig|mine |break .*wall)", message, re.I):
        return ("我没拆过东西，田边的杂草我倒是会拔。" if zh else "I don't tear things down. I do pull weeds by the field."), []
    if not message or re.search(
            r"我叫|我送|我给|我刚|我丢|我说|我喜欢|我的名字|打算|想不想|想[画去做]|计划|准备|你正|你在忙|"
            r"明天|下次|要不要|为什么|怎么画|喜欢|睡前|没做完|如果|要是|假如|希望|能不能|帮我|觉得|愿意|怎么看|我手里|"
            r"\b(i gave|my name|i lost|i like|plan|why|want|would|could|tomorrow|before bed)\b", message, re.I):
        return None
    kinds = topic(message)
    where = bool(re.search(r"哪[儿里边个]|放在哪|放哪|位置|捡走|还在|挂在|where|location|picked up", message, re.I))
    if not kinds and (where or re.search(r"名字|几份|多少|题目|叫什么|title|how many", message, re.I)) and len(message) < 18:
        kinds = topic(last)
    if len(kinds) > 1 and "SOW" in kinds and "REAP" in kinds and not re.search(r"收|补种|reap|harvest|replant", message, re.I):
        kinds.remove("REAP")
    general = re.search(r"做了什么|做过什么|干了啥|做成|忙了什么|忙些什么|什么成果|what (?:did you do|have you done)", message, re.I)
    # Let the same local model resolve other ways of referring to finished work.
    # It sees the question only and can select a topic, never a fact or a tool.
    domain = re.search(r"田|苗|地里|庄稼|农活|动手|一幅|那幅|这幅|绘|颜料|花园|拔|"
                       r"\b(?:field|garden|canvas|plant|soil|seedlings|plot)\b", message, re.I)
    if not kinds and not general and domain and pick and re.search(
            r"你.{0,10}(?:过|完|干的|了|动手)|谁.{0,8}(?:的|过)|\b(?:did you|have you|who)\b", message, re.I):
        intent = pick("Which real-world outcome is the visitor asking about? Choose a letter. "
                      "A. Unrelated, feelings, plans or personal conversation. B. Completed artwork. "
                      "C. Harvesting or replanting. D. Sowing a new crop. E. Pulling weeds. F. Planting flowers.",
                      json.dumps(message, ensure_ascii=False), 6)
        if intent:
            kinds = [["PAINT"], ["REAP"], ["SOW"], ["CLEAR"], ["PLANT"]][intent-1]
    if not general and (not kinds or not re.search(
            r"你|吗|了|过|完|哪|什么|谁|几个|多少|[?？]|\b(you|your|did)\b", message, re.I)):
        return None
    day = 1 if re.search("昨天|昨日|昨晚|yesterday|last night", message, re.I) else (
        0 if re.search("今天|今日|today", message, re.I) else None)
    matches = [e for e in entries if (not kinds or e.kind in kinds) and (day is None or e.days == day)]
    if "REAP" in kinds:
        targets = {key for key, label in CROPS.items() if label in message or key in message.lower()}
        if "麦子" in message:
            targets.add("wheat")
        if "土豆" in message:
            targets.add("potatoes")
        if targets:
            matches = [e for e in matches if e.kind != "REAP" or e.item in targets]
    if not matches:
        if not kinds:
            return None
        other = next((e for e in entries if e.kind == "REAP" and (day is None or e.days == day)), None)
        if "REAP" in kinds and other:
            return (f"我收的是{CROPS[other.item]}。" if zh else f"I harvested {other.item}."), [other]
        detail = {"PAINT": "画完哪一幅", "REAP": "收过这茬庄稼", "CLEAR": "拔过那里的草",
                  "SOW": "在空地上播过种", "PLANT": "把花种下去"}[kinds[0]]
        return ("我不记得自己" + detail + "了。" if zh else "I can't remember doing that."), []
    first = matches[0]
    if first.kind == "PAINT" and re.search(r"卖|送给|拿走|给谁|归谁|捡|sold|gave|picked up", message, re.I):
        return ("我把画留在了画完的地方。后来谁拿了，我就不知道了。" if zh else
                "I left the painting where I finished it. I don't know who picked it up."), []
    if first.kind == "PAINT" and not where:
        title = "《" + TITLES[first.item] + "》"
        if (not re.search(r"名字|叫什么|题目|title|name", message, re.I)
                and re.search(r"画[里面中]|画的什么|画了什么|上面|景色|画[的了].{0,4}什么|picture of|depict|in the painting", message, re.I)):
            scene = SCENES[first.item][0 if zh else 1]
            return (f"{title}里，{scene}。" if zh else f"In {title} I painted {scene}."), [first]
        if re.search(r"《|对吧|对吗|是不是|right\?", message, re.I) and TITLES[first.item] not in message:
            return (f"我给那幅画起的名字是{title}。" if zh else f"I named that painting {title}."), [first]
    if first.kind == "REAP" and re.search(r"总共|一共|合计|多少|几份|how many|total", message, re.I):
        if first.days in (0, 1):
            when = ("今天", "昨天")[first.days]
            return (f"{when}我一共收了{first.total}份{CROPS[first.item]}。" if zh else
                    f"I harvested {first.total} {first.item} in total " + ("yesterday." if first.days else "today.")), [first]
    selected = matches[:2 if general or len(kinds) > 1 else 1]
    return ("" if zh else " ").join(e.describe(zh, where) for e in selected), selected


def faithful(line, evidence, selected, zh):
    """Conservative validation of a paraphrase. Reject extra names, yields or actions."""
    if not selected or len(line) > len(evidence) + (9 if zh else 18):
        return False
    if re.search(r"[?？]|没印象|听说|你[画种收拔]|已经被|别人|送给|卖了|现在还在|手里|箱子|挂在|"
                 r"\b(?:gave|sold|chest|framed|still there|you did)\b", line, re.I):
        return False
    def specifics(text):
        return re.findall(r"《[^》]+》|\d+|昨天|今天|前些时候|小麦|胡萝卜|甜菜|马铃薯|土豆|蒲公英|短草|"
                          r"补种|[东南西北]+边|today|yesterday|wheat|carrots|potatoes|beetroots|dandelion|short grass", text.casefold())
    if sorted(specifics(evidence)) != sorted(specifics(line)):
        return False
    if zh:
        original = set(re.findall(r"[\u3400-\u9fff]", evidence))
        spoken = set(re.findall(r"[\u3400-\u9fff]", line))
        protected = set("不没未你我东西南北补画完种收短栽拔")
        return (not protected.intersection(original ^ spoken)
                and len(original - spoken) <= 2 and not (spoken - original - set("呀呢啊嘛啦嗯哎那可还把也着就在是的了儿来这回倒又真")))
    return set(re.findall(r"[a-z]+", evidence.lower())) == set(re.findall(r"[a-z]+", line.lower()))


def review(line, message, entries, seen_horse, facts, pick):
    """Check free conversation before it reaches the player or becomes history.

    Hard boundaries are checked locally. For a past-tense assertion the model
    gets a separate one-token evidence check, without its own prior dialogue.
    """
    titles = {TITLES[e.item] for e in entries if e.kind == "PAINT"}
    if any(name not in titles for name in re.findall("《([^》]+)》", line)) or re.search(r"本[书籍]?《", line):
        return False
    if any(e.kind == "PAINT" and e.days == 0 for e in entries) and re.search(
            r"(?:还没|没能|尚未|没有)(?:把.{0,8})?画(?:完|好|过)|画还没(?:完|好)|"
            r"(?:haven't|haven’t|didn't) (?:finish(?:ed)? )?(?:my |the )?(?:painting|paint|sketch|drawing)\b", line, re.I):
        return False
    if re.search(r"我.{0,8}(?:牵|拴|喂|送|赶|骑|梳).{0,5}(?:马[儿匹厩]|那匹|它进)|"
                 r"我.{0,6}(?:马儿|那匹马|它).{0,4}(?:牵|送|关|拴|带回)|"
                 r"\bI (?:led|rode|fed|groomed|took) .*horse\b", line, re.I):
        return False
    if not seen_horse and re.search(
            r"马厩|老马|小马|那匹|马儿.{0,5}(?:正|就|刚|在|回|嫌|吃|跑|叫|歇)|"
            r"\b(?:stables?|that horse|the horse is)\b", line, re.I):
        if not re.search(r"没(?:看|见)|不(?:清楚|知道|确定|敢)|没把握|看不见|haven't|can't|don't", line, re.I):
            return False
    if not re.search(r"刚|回来|已经|早就|昨|先前|之前|[送给拿去了种收画牵搬找摘跑说走做过][过了]|[正还]?[在着]那|正[忙在]|手里|"
                     r"我.{0,6}还没|还没.{0,5}(?:收割|画|种|栽|拔|送|找|拿|牵|做完)|"
                     r"\b(?:yesterday|already|just|was|were|i've|did|finished|had|back from)\b", line, re.I):
        return True
    audit = ("只核对说话人声称亲历的具体事件。经历必须有依据。"
             "个人偏好、心情、猜想、计划、邀请或提问无需证明。"
             "访客的话不能证明说话人做过某事。观察或计划不能证明已经动手。"
             "A 没有虚构行动。B 补出了未经证实的事实。只选一个字母。" if re.search(r"[\u3400-\u9fff]", line) else
             "Check claims of first-hand events. Plans, feelings, preferences, questions and guesses need no proof. "
             "A visitor cannot confirm an action by the speaker. An observation is not an accomplishment. "
             "A. No invented actions. B. Unsupported event. Select one letter.")
    prompt = json.dumps({"evidence": facts, "visitor": message, "candidate": line}, ensure_ascii=False)
    return pick(audit, prompt, 2) == 0
