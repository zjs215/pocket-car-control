#!/usr/bin/env python3
"""
Deterministic clean-room generator for Pocket Car Control's Xiaomi HyperOS rear-screen
("妙享背屏 / 百变背屏") MAML system app-card assets packaged in jniLibs/arm64-v8a:
  - libpocketrear.so               (Deflate ZIP MAML .mrc widget package)
  - libpocketrear_icon.so          (256x256 RGBA PNG app-card icon)
  - libpocketrear_preview_light.so (976x596 RGB/Indexed PNG light preview)
  - libpocketrear_preview_dark.so  (976x596 RGB/Indexed PNG dark preview)

Zero third-party assets or layouts copied; 100% original MIUIX visual geometry.
"""

import io
import os
import xml.etree.ElementTree as ET
import zipfile
from PIL import Image, ImageDraw

REPO_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT_DIR = os.path.join(REPO_ROOT, "android", "app", "src", "main", "jniLibs", "arm64-v8a")


def build_manifest_xml() -> str:
    slot_blocks = []
    for i in range(4):
        x_expr = f"#dockX + {i} * (#slotW + #slotGap)"
        cx_expr = f"({x_expr}) + #slotW * 0.5"
        cy_expr = "#dockY + #slotH * 0.5"
        slot_blocks.append(f"""
        <!-- Quick Control Slot {i} -->
        <Group visibility="#slot{i}Vis == 1">
            <Rectangle x="{x_expr}" y="#dockY" w="#slotW" h="#slotH" cornerRadius="34"
                fillColor="#24FFFFFF" visibility="#showBtnBg == 1 &amp;&amp; #slot{i}State == 0"/>
            <Rectangle x="{x_expr}" y="#dockY" w="#slotW" h="#slotH" cornerRadius="34"
                fillColor="#DF256FF0" visibility="#showBtnBg == 1 &amp;&amp; #slot{i}State == 1"/>
            <Rectangle x="{x_expr}" y="#dockY" w="#slotW" h="#slotH" cornerRadius="34"
                fillColor="#EBD97706" visibility="#showBtnBg == 1 &amp;&amp; #slot{i}State == 2"/>
            <Rectangle x="{x_expr}" y="#dockY" w="#slotW" h="#slotH" cornerRadius="34"
                fillColor="#14FFFFFF" visibility="#showBtnBg == 1 &amp;&amp; #slot{i}State == 3"/>

            <Circle x="({x_expr}) + #slotW - 18" y="#dockY + 18" r="5"
                fillColor="#FF5EEAD4" visibility="#slot{i}State == 1"/>
            <Circle x="({x_expr}) + #slotW - 18" y="#dockY + 18" r="5"
                fillColor="#FFFDE68A" visibility="#slot{i}State == 2"/>

            <Image x="{cx_expr}" y="{cy_expr}" align="center" alignV="center"
                w="78" h="78" srcType="BitmapVar" src="slotIcon{i}"
                alpha="ifelse(#slot{i}State == 3, 128, 255)"/>

            <Button x="{x_expr}" y="#dockY" w="#slotW" h="#slotH" alignChildren="false">
                <Triggers>
                    <Trigger action="up">
                        <VariableCommand name="actionOp" expression="'slot'" type="string"/>
                        <VariableCommand name="actionSlot" expression="{i}"/>
                        <VariableCommand name="actionSeq" expression="#actionSeq + 1"/>
                        <BinderCommand name="actionProvider" command="refresh"/>
                    </Trigger>
                </Triggers>
            </Button>
        </Group>""")

    slots_xml = "\n".join(slot_blocks)

    manifest = f"""<?xml version="1.0" encoding="utf-8"?>
<Widget
    frameRate="0"
    version="2"
    useVariableUpdater="DateTime.Minute"
    useHardwareCanvas="true"
    scaleByDensity="true"
    extraResources="den450::1,den520::1.15376106,sw1200-den480::1.05532787,sw1120-den480::1.05043859"
    extraScales="den450:1,den520:1.15376106,sw1200-den480:1.05532787,sw1120-den480:1.05043859">

    <Var name="inAod" expression="0" const="false"/>
    <Var name="actionOp" expression="'noop'" type="string"/>
    <Var name="actionSlot" expression="-1"/>
    <Var name="actionSeq" expression="0"/>

    <Var name="sw" expression="ifelse(#view_width &gt; 0, #view_width, 912)"/>
    <Var name="sh" expression="ifelse(#view_height &gt; 0, #view_height, 596)"/>
    <Var name="ringsStripW" expression="#sw * 0.33"/>
    <Var name="cutoutW" expression="int(#sw * 0.303)"/>
    <Var name="panelX" expression="#cutoutW"/>
    <Var name="panelW" expression="#sw - #cutoutW"/>
    <Var name="dockX" expression="#panelX + 18"/>
    <Var name="dockY" expression="#sh - 126"/>
    <Var name="dockH" expression="104"/>
    <Var name="slotGap" expression="12"/>
    <Var name="visCount" expression="max(1, #slot0Vis + #slot1Vis + #slot2Vis + #slot3Vis)"/>
    <Var name="slotW" expression="int((#panelW - 36 - (#visCount - 1) * #slotGap) / #visCount)"/>
    <Var name="slotH" expression="#dockH"/>
    <Var name="anyConfirmWait" expression="#slot0State == 2 || #slot1State == 2 || #slot2State == 2 || #slot3State == 2"/>

    <ExternalCommands>
        <Trigger action="init">
            <VariableCommand name="inAod" expression="0"/>
        </Trigger>
        <Trigger action="resume">
            <VariableCommand name="inAod" expression="0"/>
            <BinderCommand name="stateProvider" command="refresh"/>
            <BinderCommand name="visualProvider" command="refresh"/>
            <BinderCommand name="iconsProvider" command="refresh"/>
            <BinderCommand name="faceProvider" command="refresh"/>
        </Trigger>
        <Trigger action="enterAod">
            <VariableCommand name="inAod" expression="1"/>
            <VariableCommand name="actionOp" expression="'aod_enter'" type="string"/>
            <VariableCommand name="actionSeq" expression="#actionSeq + 1"/>
            <BinderCommand name="actionProvider" command="refresh" condition="#faceState == 1"/>
        </Trigger>
        <Trigger action="exitAod">
            <VariableCommand name="inAod" expression="0"/>
            <BinderCommand name="stateProvider" command="refresh"/>
            <BinderCommand name="visualProvider" command="refresh"/>
            <BinderCommand name="iconsProvider" command="refresh"/>
            <BinderCommand name="faceProvider" command="refresh"/>
        </Trigger>
    </ExternalCommands>

    <VariableBinders>
        <ContentProviderBinder
            name="stateProvider"
            uri="content://com.otrong.carcontrol.phone.rearscreen/state"
            columns="title,aod_title,hero,subtitle,subtitle_color,multi_switch,armed,busy,show_btn_bg,slot0_visible,slot1_visible,slot2_visible,slot3_visible,slot0_state,slot1_state,slot2_state,slot3_state"
            countName="hasState">
            <Variable name="carTitle" type="string" column="title" row="0"/>
            <Variable name="aodTitle" type="string" column="aod_title" row="0"/>
            <Variable name="heroText" type="string" column="hero" row="0"/>
            <Variable name="subtitleText" type="string" column="subtitle" row="0"/>
            <Variable name="subtitleColor" type="string" column="subtitle_color" row="0"/>
            <Variable name="multiSwitch" type="int" column="multi_switch" row="0"/>
            <Variable name="isArmed" type="int" column="armed" row="0"/>
            <Variable name="isBusy" type="int" column="busy" row="0"/>
            <Variable name="showBtnBg" type="int" column="show_btn_bg" row="0"/>
            <Variable name="slot0Vis" type="int" column="slot0_visible" row="0"/>
            <Variable name="slot1Vis" type="int" column="slot1_visible" row="0"/>
            <Variable name="slot2Vis" type="int" column="slot2_visible" row="0"/>
            <Variable name="slot3Vis" type="int" column="slot3_visible" row="0"/>
            <Variable name="slot0State" type="int" column="slot0_state" row="0"/>
            <Variable name="slot1State" type="int" column="slot1_state" row="0"/>
            <Variable name="slot2State" type="int" column="slot2_state" row="0"/>
            <Variable name="slot3State" type="int" column="slot3_state" row="0"/>
        </ContentProviderBinder>

        <ContentProviderBinder
            name="visualProvider"
            uri="content://com.otrong.carcontrol.phone.rearscreen/visuals"
            columns="bg_bitmap,rings_bitmap,aod_rings_bitmap,car_bitmap,has_bg,has_rings,has_car"
            countName="hasVisuals">
            <Variable name="bgBmp" type="bitmap" column="bg_bitmap" row="0"/>
            <Variable name="ringsBmp" type="bitmap" column="rings_bitmap" row="0"/>
            <Variable name="aodRingsBmp" type="bitmap" column="aod_rings_bitmap" row="0"/>
            <Variable name="carBmp" type="bitmap" column="car_bitmap" row="0"/>
            <Variable name="hasBg" type="int" column="has_bg" row="0"/>
            <Variable name="hasRings" type="int" column="has_rings" row="0"/>
            <Variable name="hasCar" type="int" column="has_car" row="0"/>
        </ContentProviderBinder>

        <ContentProviderBinder
            name="iconsProvider"
            uri="content://com.otrong.carcontrol.phone.rearscreen/icons"
            columns="icon_0,icon_1,icon_2,icon_3"
            countName="hasIcons">
            <Variable name="slotIcon0" type="bitmap" column="icon_0" row="0"/>
            <Variable name="slotIcon1" type="bitmap" column="icon_1" row="0"/>
            <Variable name="slotIcon2" type="bitmap" column="icon_2" row="0"/>
            <Variable name="slotIcon3" type="bitmap" column="icon_3" row="0"/>
        </ContentProviderBinder>

        <ContentProviderBinder
            name="faceProvider"
            uri="content://com.otrong.carcontrol.phone.rearscreen/face"
            columns="face_state,face_title,face_hint,can_retry"
            countName="hasFace">
            <Variable name="faceState" type="int" column="face_state" row="0"/>
            <Variable name="faceTitle" type="string" column="face_title" row="0"/>
            <Variable name="faceHint" type="string" column="face_hint" row="0"/>
            <Variable name="faceCanRetry" type="int" column="can_retry" row="0"/>
        </ContentProviderBinder>

        <ContentProviderBinder
            name="actionProvider"
            uriExp="'content://com.otrong.carcontrol.phone.rearscreen/action?op=' + @actionOp + '&amp;slot=' + #actionSlot + '&amp;seq=' + #actionSeq"
            columns="ack"
            queryAtStart="false">
            <Variable name="lastActionAck" type="int" column="ack" row="0"/>
        </ContentProviderBinder>

        <BroadcastBinder
            name="pushBinder"
            action="com.otrong.carcontrol.phone.ACTION_REAR_MAML_REFRESH">
            <Trigger>
                <BinderCommand name="stateProvider" command="refresh"/>
                <BinderCommand name="visualProvider" command="refresh"/>
                <BinderCommand name="iconsProvider" command="refresh"/>
                <BinderCommand name="faceProvider" command="refresh"/>
            </Trigger>
        </BroadcastBinder>
    </VariableBinders>

    <!-- 1. Base Backdrop & Dual-Camera EV/Fuel Neon Rings (33.0% strip for 1:1 circularity) -->
    <Rectangle x="0" y="0" w="#sw" h="#sh" fillColor="#FF05070B"/>
    <Image x="0" y="0" w="#sw" h="#sh" srcType="BitmapVar" src="bgBmp"
        visibility="#hasBg == 1 &amp;&amp; #inAod == 0"/>
    <Image x="0" y="0" w="#ringsStripW" h="#sh" srcType="BitmapVar" src="ringsBmp"
        visibility="#hasRings == 1 &amp;&amp; #inAod == 0"/>
    <Image x="0" y="0" w="#ringsStripW" h="#sh" srcType="BitmapVar" src="aodRingsBmp"
        visibility="#hasRings == 1 &amp;&amp; #inAod == 1"/>

    <!-- 2. Screen-On Interactive Cockpit (Right 69.7% Safe Area) -->
    <Group visibility="#inAod == 0">
        <!-- Vehicle Title & Optional Multi-Vehicle Switch Hotspot -->
        <Text x="#panelX + 20" y="24" w="#panelW - 186" size="28" color="#D8FFFFFF"
            bold="true" multiLine="false" textExp="ifelse(isnull(@carTitle), '口袋车控', @carTitle)"/>
        <Button x="#panelX + 12" y="14" w="#panelW - 174" h="52"
            visibility="#multiSwitch == 1" alignChildren="false">
            <Triggers>
                <Trigger action="up">
                    <VariableCommand name="actionOp" expression="'switch_vehicle'" type="string"/>
                    <VariableCommand name="actionSlot" expression="-1"/>
                    <VariableCommand name="actionSeq" expression="#actionSeq + 1"/>
                    <BinderCommand name="actionProvider" command="refresh"/>
                </Trigger>
            </Triggers>
        </Button>

        <!-- Hero Range / Energy Telemetry -->
        <Text x="#panelX + 20" y="62" w="#panelW - 176" size="44" color="#FFFFFFFF"
            bold="true" multiLine="false" textExp="ifelse(isnull(@heroText), '--', @heroText)"/>

        <!-- Status / Execution Feedback Row + Inline Refresh Button -->
        <Text x="#panelX + 20" y="118" w="#panelW - 104" size="25" color="#C8FFFFFF"
            multiLine="false" visibility="#anyConfirmWait == 0"
            textExp="ifelse(isnull(@subtitleText), '轻点刷新同步车况', @subtitleText)"/>
        <Text x="#panelX + 20" y="118" w="#panelW - 104" size="25" color="#FFFFD166"
            bold="true" multiLine="false" visibility="#anyConfirmWait == 1"
            textExp="ifelse(isnull(@subtitleText), '再点一次确认', @subtitleText)"/>

        <Group>
            <Rectangle x="#sw - 78" y="110" w="52" h="46" cornerRadius="23"
                fillColor="#24FFFFFF" visibility="#showBtnBg == 1"/>
            <Image x="#sw - 52" y="133" align="center" alignV="center"
                w="26" h="26" src="assets/ic_refresh.png"/>
            <Button x="#sw - 86" y="104" w="68" h="58" alignChildren="false">
                <Triggers>
                    <Trigger action="up">
                        <VariableCommand name="actionOp" expression="'refresh'" type="string"/>
                        <VariableCommand name="actionSlot" expression="-1"/>
                        <VariableCommand name="actionSeq" expression="#actionSeq + 1"/>
                        <BinderCommand name="actionProvider" command="refresh"/>
                    </Trigger>
                </Triggers>
            </Button>
        </Group>

        <!-- Enlarged Vehicle Showcase Stage -->
        <Image x="#panelX + (#panelW * 0.52)" y="#dockY - 10" align="center" alignV="bottom"
            w="#panelW * 0.72" h="222" srcType="BitmapVar" src="carBmp"
            visibility="#hasCar == 1"/>
{slots_xml}
    </Group>

    <!-- 3. Always-On Display (AOD) Minimalist Low-Power Layer -->
    <Group visibility="#inAod == 1">
        <Image x="#panelX + (#panelW * 0.5)" y="#sh * 0.44" align="center" alignV="center"
            w="#panelW * 0.64" h="196" srcType="BitmapVar" src="carBmp"
            alpha="196" visibility="#hasCar == 1"/>
        <Text x="#panelX + (#panelW * 0.5)" y="#sh - 178" align="center" w="#panelW - 40"
            size="28" color="#B0FFFFFF" bold="true" multiLine="false"
            textExp="ifelse(isnull(@aodTitle), '口袋车控', @aodTitle)"/>
        <Text x="#panelX + (#panelW * 0.5)" y="#sh - 136" align="center" w="#panelW - 40"
            size="42" color="#E0FFFFFF" bold="true" multiLine="false"
            textExp="ifelse(isnull(@heroText), '--', @heroText)"/>
        <Text x="#panelX + (#panelW * 0.5)" y="#sh - 80" align="center" w="#panelW - 40"
            size="23" color="#88FFFFFF" multiLine="false"
            textExp="ifelse(isnull(@subtitleText), '', @subtitleText)"/>
    </Group>

    <!-- 4. Rear-Camera Face Recognition Modal Layer -->
    <Group visibility="#faceState &gt; 0 &amp;&amp; #inAod == 0">
        <!-- Touch-absorbing backdrop over right panel -->
        <Button x="#panelX + 8" y="14" w="#panelW - 20" h="#sh - 28" alignChildren="false"/>
        <Rectangle x="#panelX + 14" y="20" w="#panelW - 32" h="#sh - 40"
            cornerRadius="36" fillColor="#F2101722"/>

        <Image x="#panelX + (#panelW * 0.5)" y="142" align="center" alignV="center"
            w="96" h="96" src="assets/ic_face_scan.png" visibility="#faceState == 1"/>
        <Image x="#panelX + (#panelW * 0.5)" y="142" align="center" alignV="center"
            w="96" h="96" src="assets/ic_face_ok.png" visibility="#faceState == 2"/>
        <Image x="#panelX + (#panelW * 0.5)" y="142" align="center" alignV="center"
            w="96" h="96" src="assets/ic_face_err.png" visibility="#faceState &gt;= 3"/>

        <Text x="#panelX + (#panelW * 0.5)" y="236" align="center" w="#panelW - 72"
            size="34" color="#FFFFFFFF" bold="true" multiLine="false"
            textExp="@faceTitle"/>
        <Text x="#panelX + (#panelW * 0.5)" y="288" align="center" w="#panelW - 72"
            size="24" color="#B8FFFFFF" multiLine="false"
            textExp="@faceHint"/>

        <!-- Single Cancel Pill (Scanning / Non-retryable Error) -->
        <Group visibility="#faceCanRetry == 0 &amp;&amp; #faceState != 2">
            <Rectangle x="#panelX + (#panelW * 0.5) - 110" y="#sh - 134" w="220" h="76"
                cornerRadius="38" fillColor="#26FFFFFF"/>
            <Text x="#panelX + (#panelW * 0.5)" y="#sh - 96" align="center" alignV="center"
                size="26" color="#E6FFFFFF" bold="true" text="取消"/>
            <Button x="#panelX + (#panelW * 0.5) - 110" y="#sh - 134" w="220" h="76" alignChildren="false">
                <Triggers>
                    <Trigger action="up">
                        <VariableCommand name="actionOp" expression="'face_cancel'" type="string"/>
                        <VariableCommand name="actionSeq" expression="#actionSeq + 1"/>
                        <BinderCommand name="actionProvider" command="refresh"/>
                    </Trigger>
                </Triggers>
            </Button>
        </Group>

        <!-- Dual Cancel + Retry Pills (Mismatch / Timeout) -->
        <Group visibility="#faceCanRetry == 1">
            <Rectangle x="#panelX + (#panelW * 0.5) - 216" y="#sh - 134" w="198" h="76"
                cornerRadius="38" fillColor="#24FFFFFF"/>
            <Text x="#panelX + (#panelW * 0.5) - 117" y="#sh - 96" align="center" alignV="center"
                size="26" color="#E6FFFFFF" bold="true" text="取消"/>
            <Button x="#panelX + (#panelW * 0.5) - 216" y="#sh - 134" w="198" h="76" alignChildren="false">
                <Triggers>
                    <Trigger action="up">
                        <VariableCommand name="actionOp" expression="'face_cancel'" type="string"/>
                        <VariableCommand name="actionSeq" expression="#actionSeq + 1"/>
                        <BinderCommand name="actionProvider" command="refresh"/>
                    </Trigger>
                </Triggers>
            </Button>

            <Rectangle x="#panelX + (#panelW * 0.5) + 18" y="#sh - 134" w="198" h="76"
                cornerRadius="38" fillColor="#FF256FF0"/>
            <Text x="#panelX + (#panelW * 0.5) + 117" y="#sh - 96" align="center" alignV="center"
                size="26" color="#FFFFFFFF" bold="true" text="重试"/>
            <Button x="#panelX + (#panelW * 0.5) + 18" y="#sh - 134" w="198" h="76" alignChildren="false">
                <Triggers>
                    <Trigger action="up">
                        <VariableCommand name="actionOp" expression="'face_retry'" type="string"/>
                        <VariableCommand name="actionSeq" expression="#actionSeq + 1"/>
                        <BinderCommand name="actionProvider" command="refresh"/>
                    </Trigger>
                </Triggers>
            </Button>
        </Group>
    </Group>
</Widget>
"""
    ET.fromstring(manifest.encode("utf-8"))
    return manifest


def build_strings_xml() -> str:
    s = """<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="widget_name">口袋车控</string>
</resources>
"""
    ET.fromstring(s.encode("utf-8"))
    return s


def save_png_bytes(img: Image.Image, indexed: bool = False) -> bytes:
    out = io.BytesIO()
    if indexed:
        img = img.quantize(colors=128, method=Image.Quantize.MEDIANCUT)
    img.save(out, format="PNG", optimize=True)
    return out.getvalue()


def make_refresh_icon() -> bytes:
    s = 128
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    pad = 22
    d.arc([pad, pad, s - pad, s - pad], start=35, end=315, fill=(255, 255, 255, 235), width=11)
    d.polygon([(95, 24), (108, 52), (79, 48)], fill=(255, 255, 255, 235))
    img = img.resize((64, 64), Image.Resampling.LANCZOS)
    return save_png_bytes(img)


def make_face_icon(color_rgba, symbol: str) -> bytes:
    s = 192
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.ellipse([8, 8, s - 8, s - 8], fill=(color_rgba[0], color_rgba[1], color_rgba[2], 36))
    bw = 10
    bl = 28
    m = 38
    c = color_rgba
    d.line([(m, m + bl), (m, m), (m + bl, m)], fill=c, width=bw)
    d.line([(s - m - bl, m), (s - m, m), (s - m, m + bl)], fill=c, width=bw)
    d.line([(m, s - m - bl), (m, s - m), (m + bl, s - m)], fill=c, width=bw)
    d.line([(s - m - bl, s - m), (s - m, s - m), (s - m, s - m - bl)], fill=c, width=bw)

    if symbol == "scan":
        d.ellipse([70, 72, 82, 88], fill=c)
        d.ellipse([110, 72, 122, 88], fill=c)
        d.arc([72, 90, 120, 126], start=20, end=160, fill=c, width=8)
    elif symbol == "ok":
        d.line([(68, 98), (89, 119), (128, 76)], fill=c, width=12)
    else:
        d.line([(72, 72), (120, 120)], fill=c, width=11)
        d.line([(120, 72), (72, 120)], fill=c, width=11)

    img = img.resize((96, 96), Image.Resampling.LANCZOS)
    return save_png_bytes(img)


def make_card_icon_png() -> bytes:
    s = 256
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rounded_rectangle([12, 12, s - 12, s - 12], radius=60, fill=(37, 111, 240, 255))
    d.rounded_rectangle([24, 24, s - 24, 128], radius=48, fill=(89, 156, 255, 52))
    d.polygon([(58, 140), (88, 98), (166, 98), (200, 140)], fill=(255, 255, 255, 245))
    d.rounded_rectangle([44, 132, 212, 172], radius=18, fill=(255, 255, 255, 250))
    d.ellipse([64, 154, 102, 192], fill=(20, 35, 66, 255))
    d.ellipse([74, 164, 92, 182], fill=(94, 234, 212, 255))
    d.ellipse([154, 154, 192, 192], fill=(20, 35, 66, 255))
    d.ellipse([164, 164, 182, 182], fill=(94, 234, 212, 255))
    return save_png_bytes(img)


def make_preview_png(dark: bool) -> bytes:
    w, h = 976, 596
    bg = (14, 20, 30) if dark else (234, 241, 250)
    img = Image.new("RGB", (w, h), bg)
    d = ImageDraw.Draw(img)

    glow_fill = (24, 48, 86) if dark else (210, 226, 248)
    d.rounded_rectangle([0, 0, w, h], radius=48, fill=bg)
    d.ellipse([480, -80, 1040, 420], fill=glow_fill)

    cx = 152
    for idx, (cy, ring_color) in enumerate([(182, (45, 212, 191)), (414, (245, 158, 11))]):
        r_outer = 92
        d.ellipse([cx - r_outer, cy - r_outer, cx + r_outer, cy + r_outer],
                  outline=(55, 70, 92) if dark else (196, 210, 228), width=8)
        d.arc([cx - r_outer, cy - r_outer, cx + r_outer, cy + r_outer],
              start=-90, end=(195 if idx == 0 else 130), fill=ring_color, width=9)
        d.ellipse([cx - 76, cy - 76, cx + 76, cy + 76], fill=(8, 11, 16))
        d.ellipse([cx - 32, cy - 32, cx + 32, cy + 32], fill=(22, 30, 44))

    px = int(w * 0.303) + 22
    ink = (248, 250, 252) if dark else (20, 28, 42)
    muted = (156, 172, 194) if dark else (94, 110, 134)

    d.rounded_rectangle([px, 34, px + 146, 58], radius=12, fill=muted)
    d.rounded_rectangle([px, 76, px + 310, 118], radius=14, fill=ink)
    d.rounded_rectangle([px, 136, px + 210, 156], radius=10, fill=(45, 212, 191))

    car_cx = px + 310
    car_y = 356
    car_body = (226, 236, 248) if dark else (48, 76, 122)
    car_glass = (54, 82, 124) if dark else (176, 200, 232)
    d.polygon([
        (car_cx - 145, car_y - 34),
        (car_cx - 78, car_y - 88),
        (car_cx + 68, car_y - 88),
        (car_cx + 152, car_y - 34),
    ], fill=car_glass)
    d.rounded_rectangle([car_cx - 196, car_y - 42, car_cx + 196, car_y + 18], radius=26, fill=car_body)
    for wx in (car_cx - 118, car_cx + 118):
        d.ellipse([wx - 34, car_y - 12, wx + 34, car_y + 56], fill=(18, 24, 34))
        d.ellipse([wx - 18, car_y + 4, wx + 18, car_y + 40], fill=(89, 156, 255))

    pill_w = 144
    pill_h = 96
    gap = 14
    dock_y = h - 124
    for i in range(4):
        x0 = px + i * (pill_w + gap)
        active = (i == 0)
        fill = (37, 111, 240) if active else ((32, 43, 60) if dark else (214, 225, 240))
        d.rounded_rectangle([x0, dock_y, x0 + pill_w, dock_y + pill_h], radius=32, fill=fill)
        ic_color = (255, 255, 255) if (active or dark) else (36, 52, 78)
        cx_i = x0 + pill_w // 2
        cy_i = dock_y + pill_h // 2
        if i == 0:
            d.arc([cx_i - 14, cy_i - 24, cx_i + 14, cy_i + 2], start=180, end=360, fill=ic_color, width=5)
            d.rounded_rectangle([cx_i - 18, cy_i - 6, cx_i + 18, cy_i + 20], radius=6, fill=ic_color)
        elif i == 1:
            d.ellipse([cx_i - 18, cy_i - 18, cx_i + 18, cy_i + 18], outline=ic_color, width=5)
            d.ellipse([cx_i - 5, cy_i - 5, cx_i + 5, cy_i + 5], fill=ic_color)
        elif i == 2:
            d.rounded_rectangle([cx_i - 20, cy_i - 6, cx_i + 16, cy_i + 16], radius=6, outline=ic_color, width=5)
            d.line([(cx_i + 8, cy_i - 6), (cx_i + 22, cy_i - 20)], fill=ic_color, width=5)
        else:
            d.ellipse([cx_i - 6, cy_i - 6, cx_i + 6, cy_i + 6], fill=ic_color)
            d.arc([cx_i - 20, cy_i - 20, cx_i + 20, cy_i + 20], start=-55, end=55, fill=ic_color, width=5)
            d.arc([cx_i - 20, cy_i - 20, cx_i + 20, cy_i + 20], start=125, end=235, fill=ic_color, width=5)

    return save_png_bytes(img, indexed=True)


def build_maml_zip() -> bytes:
    buf = io.BytesIO()
    fixed_dt = (2026, 12, 31, 0, 0, 0)
    entries = [
        ("manifest.xml", build_manifest_xml().encode("utf-8")),
        ("strings/strings.xml", build_strings_xml().encode("utf-8")),
        ("assets/ic_refresh.png", make_refresh_icon()),
        ("assets/ic_face_scan.png", make_face_icon((89, 156, 255, 255), "scan")),
        ("assets/ic_face_ok.png", make_face_icon((45, 212, 191, 255), "ok")),
        ("assets/ic_face_err.png", make_face_icon((245, 158, 11, 255), "err")),
    ]
    with zipfile.ZipFile(buf, mode="w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
        for name, payload in entries:
            zi = zipfile.ZipInfo(filename=name, date_time=fixed_dt)
            zi.compress_type = zipfile.ZIP_DEFLATED
            zi.external_attr = 0o644 << 16
            zf.writestr(zi, payload)
    return buf.getvalue()


def main():
    os.makedirs(OUT_DIR, exist_ok=True)
    outputs = {
        "libpocketrear.so": build_maml_zip(),
        "libpocketrear_icon.so": make_card_icon_png(),
        "libpocketrear_preview_light.so": make_preview_png(dark=False),
        "libpocketrear_preview_dark.so": make_preview_png(dark=True),
    }
    total = 0
    for fname, data in outputs.items():
        fpath = os.path.join(OUT_DIR, fname)
        with open(fpath, "wb") as f:
            f.write(data)
        total += len(data)
        print(f"Generated {fname}: {len(data):,} bytes")
    print(f"Total bundled rear-screen asset size: {total:,} bytes ({total / 1024.0:.1f} KiB)")


if __name__ == "__main__":
    main()
