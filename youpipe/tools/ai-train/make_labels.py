#!/usr/bin/env python3
"""Write hand labels for hand_new/ videos into handlabeled/ (v4 batch).

Boundaries below were chosen by reading the clean cue transcripts
(region.py / show_cues.py) around every sponsor-evidence hit plus head
and tail of each video; the script only snaps the chosen times to cue
edges. Categories follow handlabeled/README.md: a dedicated third-party
brand read with a code/URL/link = sponsor; the creator's own store,
products, affiliate storefront or generic affiliate-link disclosure =
selfpromo; explicit like/subscribe/comment asks = interaction.
"""
import json, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from train_models import parse_vtt

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, "hand_new")
DST = os.path.join(HERE, "handlabeled")

# vid: [(category, approx_start_s, approx_end_s, rationale)]
LABELS = {
 # Temu explainer: promotes nothing; Temu promos are the topic. Own course plug.
 "1wrAT8jCmMs": [("selfpromo", 141.6, 146.0, "Selfpromo own course: 'sign up for my free six day mini course below'")],
 # Skincare layering tutorial: no brand read; closing ask only.
 "4quzm65z10I": [("interaction", 732.0, 757.0, "Interaction: 'hit the like button, subscribe, share, bell' closing ask")],
 # Galaxy S24 unboxing: product praise is the review itself.
 "6T4TUn6Zj10": [("interaction", 833.0, 844.0, "Interaction: 'hit that like button... subscribe ring that notification bell'")],
 # CeraVe hate/love reviews: brand praise/criticism is content; own product tease at end.
 "7v5vkOfGVWM": [("selfpromo", 1683.0, 1697.0, "Selfpromo own product: 'join the wait list... purchase the product... in the description' (their launch)")],
 # Amazon favorites haul: own jewelry line restock + affiliate links are hers.
 "7W-EgXXUIqk": [("selfpromo", 815.7, 849.9, "Selfpromo own jewelry: 'my last video I gave 15% off code... restock... link down below' (own store)")],
 # DW Germany travel: straight guide, no pitch found.
 "8cvrBEe2bRU": [],
 # Flip 7 unboxing: buy links are generic affiliate disclosure, no brand read.
 "Albv2qDi-ug": [("selfpromo", 9.0, 14.0, "Selfpromo affiliate: 'links to it in the description if you want to check it out' (buy links for reviewed phone)")],
 # Mexico City guide: ticket link is an affiliate mention inside tips.
 "aW6Ca1vNeoU": [("interaction", 515.0, 523.0, "Interaction: 'give a thumbs up... subscribe on my channel' closing")],
 # Dream office tour: gear praise is content; build links only in description note.
 "AY2OSo7jEyk": [],
 # Amazon obsessed haul: own storefront plug + a dedicated Drift code read.
 "bDZ-RRQX4Q8": [
   ("selfpromo", 21.7, 33.8, "Selfpromo own storefront: 'check out my storefront... always in the link of the description box'"),
   ("sponsor", 276.0, 290.0, "Sponsor Drift: dedicated brand pitch 'check out drift... use my coupon code at drift... QR code 55% off'")],
 # Amazon must-haves: own Amazon storefront + subscribe ask in one opening plug.
 "B-fJSuGvlU8": [("selfpromo", 55.0, 68.0, "Selfpromo own storefront: 'link my Amazon storefront where you can shop all of my favorites... subscribe... bell'")],
 # Steam Deck honest review: gear praise is the review.
 "bqA1mokx1Ek": [("interaction", 1335.0, 1345.0, "Interaction: 'give this video a like subscribe to the channel' closing ask")],
 # Mexico City first-timer guide: own-channel plug + closing subscribe.
 "C6K_s6At_9k": [("interaction", 855.0, 864.0, "Interaction: closing 'subscribe!' sign-off ask")],
 # Cozy desk tour: product links in description are her affiliate disclosure.
 "c8TKpZb0bWQ": [("interaction", 925.0, 935.0, "Interaction: 'go ahead and subscribe and don't forget to like' closing")],
 # Anti-aging favorites: Dermstore partnered read with code + a code reminder.
 "CXO5hiLHmZk": [
   ("sponsor", 42.1, 63.1, "Sponsor Dermstore: 'thank you to Dermstore for partnering with me on this video... discount code... details in the description box'"),
   ("sponsor", 431.7, 437.1, "Sponsor Dermstore short reminder: 'I have my discount code, so all is not lost' (sub-6s flash)")],
 # Medicube honest review: explicitly non-sponsored channel; hard negative.
 "DdG3RQTfAFM": [("interaction", 62.0, 70.0, "Interaction: 'make sure you subscribe and hit that notification bell'")],
 # Vatican guide: own Rome guide plug + closing ask.
 "dx5reuzkr48": [("interaction", 905.0, 918.0, "Interaction: 'please be sure to like, share, and subscribe' closing")],
 # Amazon haul favorites: haul praise is content, no code read found.
 "ePJMhluBXsk": [],
 # Desk setup: Flexispot sent the frame he praises; brief sent-product pitch.
 "Gaoxt7ukBos": [("sponsor", 458.6, 495.2, "Sponsor Flexispot: praises the E6 frame then 'thank you to the team at Flexispot for sending me this desk frame' (sent product)")],
 # Mexico City first-timers: OlaFly eSIM code read; own packing list plugs.
 "gGlR1OnHl4Y": [
   ("sponsor", 360.0, 430.9, "Sponsor OlaFly eSIM: 'use our code ways of the world... 5% off... link in the description or scan the QR code... tells OlaFly we are a good partner'"),
   ("selfpromo", 281.0, 290.0, "Selfpromo own packing list: 'get my packing list in the description'")],
 # Dream desk tour: opening sponsor name-drop (sub-5s) + the Anthos chair read.
 "HBmNQFSRMY0": [
   ("sponsor", 2.9, 5.0, "Sponsor Anthos short flash: 'this video is sponsored by anthos' opening name-drop"),
   ("sponsor", 587.4, 608.0, "Sponsor Anthos: 'anos decided to sponsor the video... $200 discount code... link in the description below... thanks to anthos for sponsoring'")],
 # Cozy desk tour: gear and links are content/disclosure, no pitch read.
 "H-CyjYmuBoc": [],
 # Streamer setup tour: own merch-store story is content, not a pitch.
 "HhTLZN7sUrA": [],
 # AirPods unboxing (iJustine): own Same Brain mugs + own podcast plugs.
 "hkoWCX8sQf4": [
   ("selfpromo", 11.0, 11.25, "Selfpromo own merch: 'Same Brain Mugs, link in the description'"),
   ("selfpromo", 425.0, 440.0, "Selfpromo own podcast: 'check out our podcast... YouTube.com/samebrain'")],
 # Amazon fashion favorites: QR/link drops are her affiliate disclosure.
 "iByZBvlaB3o": [("interaction", 1410.0, 1425.0, "Interaction: 'I would love for you to subscribe to the channel' closing ask")],
 # First travel video how-to: own gear-list/newsletter/programs plug at end.
 "jOSEucrJxrw": [("selfpromo", 430.0, 445.0, "Selfpromo own programs: 'download the gear list... join my online programs' closing plug")],
 # Liverpool guide: 'not sponsored by Wong Lo Kat' joke; hard negative.
 "jy7EPQKEzv0": [("interaction", 1350.0, 1362.0, "Interaction: 'please be sure to like, share and subscribe' closing")],
 # Self-care Amazon must-haves: Kindle/product praise is content (FP bait).
 "KAeSYlrFWEU": [],
 # Quest 3 unboxing: opening sponsor mention + full VR Cover read with code.
 "l0c5FHbBuCc": [
   ("sponsor", 43.8, 57.6, "Sponsor VR Cover mention: 'this video is also sponsored by VR Cover... we'll get on to that later'"),
   ("sponsor", 875.6, 973.1, "Sponsor VR Cover: full read 'reintroduce this video sponsors VR Cover... 10% off... promo code Samuel Jones Tech Q3... down in the description... thank you for sponsoring'")],
 # Bikini haul: explicitly 'nothing is sponsored'; codes without commission.
 "l3f3j4cC5t0": [("selfpromo", 780.0, 795.0, "Selfpromo affiliate code: 'I also might have an affiliate code if you want to go shop directly' (her code)")],
 # iPhone 17 unboxing (TechDaily): straight unboxing, closing ask only.
 "lFiL6ZaF1B4": [("interaction", 645.0, 652.0, "Interaction: 'follow Tech Daily on Twitter and subscribe' closing")],
 # Spain tips (Happy to Wander): straight tips, closing ask.
 "lkWEH4oPqp0": [("interaction", 805.0, 812.0, "Interaction: 'remember to like and subscribe for more' closing")],
 # S26 Ultra unboxing: discount buy-links are generic affiliate disclosure.
 "LQXgi_DFcN8": [("selfpromo", 730.0, 742.0, "Selfpromo affiliate: 'links in the description to give you an additional discount' (buy links)")],
 # iPhone 16 (TechDaily): embedded ESR charger read with description link.
 "Lu49Stt4DF0": [("sponsor", 134.6, 221.6, "Sponsor ESR: dedicated charger pitch 'ESR's 3-in-1 MagSafe Charger... CryoBoost... Check out all of ESR's chargers... at the link in the video description below'")],
 # Desk setup (Sam): his own Interview OS plug; mouse explicitly 'Not sponsored'.
 "lvbRqstwnX8": [("selfpromo", 313.7, 331.4, "Selfpromo own product: 'I started building something... check out interview OS, I will link in the description below'")],
 # Typology serum honest review: own cheat-sheet/Project BB Blue plugs.
 "mqOzRT6gqZY": [("interaction", 480.0, 492.0, "Interaction: 'hype the video, like the video... Check out the cheat sheet' closing ask")],
 # iPhone 13 unboxing (TechDaily): straight unboxing, closing ask only.
 "NdqbaiRCzNc": [("interaction", 538.0, 544.0, "Interaction: 'subscribe the tech daily youtube channel' closing")],
 # Futuristic tech (Mrwhosetheboss): Opera read woven into the Mouthpad demo.
 "nQdXp6HKKik": [("sponsor", 1102.8, 1176.9, "Sponsor Opera: 'using the Opera browser, our sponsor... Opera's new vertical tabs... start your next project with Opera, linked in the description'")],
 # Paris guide: straight guide, comment ask at end.
 "pkBQBEtPlHE": [],
 # Travel videos for beginners: subscribe asks are the only asks.
 "QYA7Jy8Z0lA": [("interaction", 795.0, 810.0, "Interaction: 'leave me a thumbs up and also subscribe' closing ask")],
 # Home office tour: setup praise is content; like/subscribe asks marked.
 "Rfk1Oh7DMb8": [("interaction", 343.0, 352.0, "Interaction: 'be sure to like this video right now and consider subscribing'")],
 # Minimalist reviews (Doctorly): shop-link note is affiliate disclosure.
 "rgK-l3GuAC4": [("interaction", 1560.0, 1570.0, "Interaction: 'please comment like comment subscribe' closing")],
 # Coolest Amazon things: teamed-up MaryRuth's sale read + her ongoing codes.
 "RIXJxDrnXxA": [
   ("sponsor", 25.9, 56.4, "Sponsor MaryRuth's: 'I teamed up with them... back to school sale... special promo code MRO4che... extra 20% off'"),
   ("sponsor", 283.2, 306.2, "Sponsor Marie (code): 'I do have an ongoing code with them... on Amazon to get an extra 20% off... stack with their current sale'"),
   ("sponsor", 744.1, 751.7, "Sponsor Loopy short code: 'I also have an ongoing code with them... Not sponsored at all, but save 10%' (sub-8s affiliate flash)")],
 # Beauty best-of: product praise is the favorites format itself.
 "VYdpRREC1nQ": [],
 # Mexico City perfect trip: GetYourGuide booking pitch repeated in tour.
 "WwLaqvxzCZ8": [("sponsor", 290.0, 329.4, "Sponsor GetYourGuide: 'I highly encourage you to check out Get Your Guide... book this exact tour by scanning this QR code... links... down below'")],
 # Olive Young honest review: bestseller praise/criticism is content.
 "w_su-wxGlsE": [("interaction", 939.0, 944.0, "Interaction: 'make sure to give this a thumbs up' closing ask")],
 # Germany tips (Happy to Wander): straight tips, closing ask.
 "xf0byg9qO6o": [("interaction", 1005.0, 1013.0, "Interaction: 'be sure to like and subscribe' closing")],
 # Productive desk tour (Reysu): explicitly sponsorship-free; membership plug.
 "vIhgK26nDY8": [("selfpromo", 478.8, 490.0, "Selfpromo membership: 'check out this video in my channel membership... sponsorship free videos like this one possible'")],
 # Dream productivity setup: repeated 'not sponsored' disclaimers; hard negative.
 "veum1I6G__g": [],
}

def snap(cues, t0, t1):
    start = next((c["start"] for c in cues if c["start"] >= t0 - 0.01), cues[-1]["end"])
    ends = [c["end"] for c in cues if c["start"] <= t1 + 0.01]
    end = ends[-1] if ends else start + 5
    if end <= start:
        end = next((c["end"] for c in cues if c["start"] == start), start + 5)
    return round(float(start), 2), round(float(end), 2)

def main():
    only = sys.argv[1:] or list(LABELS)
    for vid in only:
        stub_f = os.path.join(SRC, f"{vid}.stub.json")
        vtt_f = os.path.join(SRC, f"{vid}.en.vtt")
        if not os.path.exists(vtt_f):
            vtts = [f for f in os.listdir(SRC) if f.startswith(vid) and f.endswith(".vtt")]
            vtt_f = os.path.join(SRC, vtts[0])
        stub = json.load(open(stub_f))
        cues = parse_vtt(vtt_f)
        segs = []
        for cat, t0, t1, why in LABELS[vid]:
            s, e = snap(cues, t0, t1)
            segs.append({"category": cat, "start": s, "end": e, "rationale": why})
        out = {"videoID": vid, "title": stub.get("title"), "channel": stub.get("channel"),
               "duration": stub.get("duration"),
               "source": "hand-labeled by agent from captions 2026-12-06 (v4 hard-negative/short-flash batch); SponsorBlock labels not consulted at labeling time",
               "segments": segs}
        json.dump(out, open(os.path.join(DST, f"{vid}.json"), "w"), indent=1, ensure_ascii=False)
        # copy caption beside label (trainer picks first <id>*.vtt)
        import shutil
        shutil.copy(vtt_f, os.path.join(DST, f"{vid}.en.vtt"))
        print(vid, "segs", len(segs), [(s["category"], round(s["end"]-s["start"],1)) for s in segs])

if __name__ == "__main__":
    main()
