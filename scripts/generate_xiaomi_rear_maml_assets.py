#!/usr/bin/env python3
"""
Deterministic clean-room generator for Pocket Car Control's Xiaomi HyperOS rear-screen
("妙享背屏 / 百变背屏") MAML system app-card assets packaged in jniLibs/arm64-v8a:
  - libpocketrear.so               (Deflate ZIP MAML .mrc widget package)
  - libpocketrear_icon.so          (256x256 RGBA PNG app-card icon)
  - libpocketrear_preview_light.so (976x596 RGB/Indexed PNG light preview)
  - libpocketrear_preview_dark.so  (976x596 RGB/Indexed PNG dark preview)

Zero third-party assets or layouts copied; 100% original MIUIX visual geometry.

CRITICAL XIAOMI MAML EXPRESSION GRAMMAR RULES:
  1. Comparison operators MUST use MAML's brace tokens:
       `}`  for `>`   | `}=` for `>=`
       `{`  for `<`   | `{=` for `<=`
     Standard `>` / `<` (`&gt;` / `&lt;`) are rejected by MAML's ExpressionTokenizer and return null (0).
  2. Logical AND MUST use `**` (double asterisk), NEVER `&&` (`&amp;&amp;`).
  3. String emptiness checks MUST use `strIsEmpty(@strVar)`, NEVER numeric-only `isnull(...)`.
  4. Under `frameRate="0"`, async ContentProviderBinder / BroadcastBinder updates MUST pulse a short
     `<FramerateController>` window and invoke `<ExternCommand command="__requestUpdate"/>` so MAML's
     hardware canvas repaints immediately without continuous idle frame ticking.
  5. `actionProvider` MUST fire a completion `<Trigger>` that clears `@actionQuery` and immediately
     refreshes `stateProvider`, `visualProvider`, `iconsProvider`, and `faceProvider` inside
     `com.xiaomi.subscreencenter` without depending solely on cross-UID broadcasts.
"""

import io
import math
import os
import xml.etree.ElementTree as ET
import zipfile
from PIL import Image, ImageDraw

REPO_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT_DIR = os.path.join(REPO_ROOT, "android", "app", "src", "main", "jniLibs", "arm64-v8a")


def assert_valid_maml_dom(root: ET.Element) -> None:
    for elem in root.iter():
        for attr_name, attr_val in elem.attrib.items():
            if ">" in attr_val or "<" in attr_val:
                raise ValueError(
                    f"Illegal XML/C comparison operator in <{elem.tag} {attr_name}=\"{attr_val}\">; "
                    "use MAML `}` / `}=` / `{` / `{=` instead."
                )
            if "&&" in attr_val:
                raise ValueError(
                    f"Illegal C logical-AND `&&` in <{elem.tag} {attr_name}=\"{attr_val}\">; "
                    "use MAML `**` instead."
                )
            if "isnull(@" in attr_val:
                raise ValueError(
                    f"Illegal numeric `isnull(@...)` on string var in <{elem.tag} {attr_name}=\"{attr_val}\">; "
                    "use `strIsEmpty(@...)` instead."
                )

    formula_vars = set()
    mutated_vars = set()
    action_has_completion_refresh = False
    for elem in root.iter():
        if elem.tag == "Var" and "expression" in elem.attrib and elem.attrib.get("const") != "true":
            vname = elem.attrib.get("name", "").strip()
            if vname:
                formula_vars.add(vname)
        elif elem.tag == "VariableCommand":
            vname = elem.attrib.get("name", "").strip()
            if vname:
                mutated_vars.add(vname)
        elif elem.tag == "BinderCommand" and elem.attrib.get("name") == "actionProvider":
            if "delay" in elem.attrib:
                raise ValueError(
                    "Illegal `delay` on `<BinderCommand name=\"actionProvider\">`; "
                    "must execute synchronously so @actionQuery is not cleared before query start."
                )
        elif elem.tag == "ContentProviderBinder" and "uriExp" in elem.attrib:
            uri_exp = elem.attrib["uriExp"]
            if "#" in uri_exp:
                raise ValueError(
                    f"Illegal numeric `#var` inside ContentProviderBinder uriExp=\"{uri_exp}\"; "
                    "MAML BinaryExpression.evaluateStr() returns null for NumberVariableExpression."
                )
            if elem.attrib.get("name") == "actionProvider":
                refreshed = {
                    bc.attrib.get("name")
                    for bc in elem.findall("./Trigger/BinderCommand")
                    if bc.attrib.get("command") == "refresh"
                }
                if {"stateProvider", "visualProvider", "iconsProvider", "faceProvider"} <= refreshed:
                    action_has_completion_refresh = True

    if not action_has_completion_refresh:
        raise ValueError(
            "actionProvider MUST include a completion <Trigger> refreshing state/visual/icons/face providers."
        )

    clobbered = sorted(formula_vars & mutated_vars)
    if clobbered:
        raise ValueError(
            f"Mutable VariableCommand target(s) {clobbered} must NOT be declared as non-const formula "
            "<Var expression=.../>, which resets them on every doTick() frame."
        )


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
                fillColor="#24FFFFFF" visibility="#showBtnBg == 1 ** #slot{i}State == 0"/>
            <Rectangle x="{x_expr}" y="#dockY" w="#slotW" h="#slotH" cornerRadius="34"
                fillColor="#DF256FF0" visibility="#showBtnBg == 1 ** #slot{i}State == 1"/>
            <Rectangle x="{x_expr}" y="#dockY" w="#slotW" h="#slotH" cornerRadius="34"
                fillColor="#EBD97706" visibility="#showBtnBg == 1 ** #slot{i}State == 2"/>
            <Rectangle x="{x_expr}" y="#dockY" w="#slotW" h="#slotH" cornerRadius="34"
                fillColor="#14FFFFFF" visibility="#showBtnBg == 1 ** #slot{i}State == 3"/>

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
                        <VariableCommand name="actionQuery" expression="'?op=slot&amp;slot={i}'" type="string"/>
                        <BinderCommand name="actionProvider" command="refresh"/>
                        <AnimationCommand target="framerateAni" command="play"/>
                    </Trigger>
                </Triggers>
            </Button>
        </Group>""")

    slots_xml = "\n".join(slot_blocks)

    manifest = f"""<?xml version="1.0" encoding="utf-8"?>
<Widget
    frameRate="0"
    version="2"
    useVariableUpdater="DateTime.Second"
    useHardwareCanvas="true"
    scaleByDensity="true"
    extraResources="den450::1,den520::1.15376106,sw1200-den480::1.05532787,sw1120-den480::1.05043859"
    extraScales="den450:1,den520:1.15376106,sw1200-den480:1.05532787,sw1120-den480:1.05043859">

    <FramerateController name="framerateAni" initPause="true" loop="false">
        <ControlPoint frameRate="60" time="0"/>
        <ControlPoint frameRate="60" time="360"/>
        <ControlPoint frameRate="0" time="400"/>
    </FramerateController>

    <Var name="sw" expression="ifelse(#view_width }} 0, #view_width, ifelse(#screen_width }} 0, #screen_width, 912))" const="false"/>
    <Var name="sh" expression="ifelse(#view_height }} 0, #view_height, ifelse(#screen_height }} 0, #screen_height, 596))" const="false"/>
    <Var name="ringsStripW" expression="#sw * 0.33" const="false"/>
    <Var name="cutoutW" expression="int(#sw * 0.303)" const="false"/>
    <Var name="panelX" expression="#cutoutW" const="false"/>
    <Var name="panelW" expression="max(320, #sw - #cutoutW)" const="false"/>
    <Var name="dockX" expression="#panelX + 18" const="false"/>
    <Var name="dockY" expression="#sh - 126" const="false"/>
    <Var name="dockH" expression="104" const="false"/>
    <Var name="slotGap" expression="12" const="false"/>
    <Var name="visCount" expression="max(1, #slot0Vis + #slot1Vis + #slot2Vis + #slot3Vis)" const="false"/>
    <Var name="slotW" expression="max(96, int((#panelW - 36 - (#visCount - 1) * #slotGap) / #visCount))" const="false"/>
    <Var name="slotH" expression="#dockH" const="false"/>
    <Var name="anyConfirmWait" expression="#slot0State == 2 || #slot1State == 2 || #slot2State == 2 || #slot3State == 2" const="false"/>
    <Var name="subColorSafe" type="string" expression="ifelse(strIsEmpty(@subtitleColor), '#C8FFFFFF', @subtitleColor)" const="false"/>
    <Var name="statusRightPad" expression="ifelse(#multiSwitch == 1, 166, 104)" const="false"/>

    <!-- Top Status Row 4-Second Segmented Carousel (Date / Weekday / Lunar / Dual-URI Xiaomi Weather) -->
    <Var name="miuiTableWeather" type="string" expression="ifelse(#hasMiuiWeatherTable }} 0 ** ifelse(strIsEmpty(@miuiTableTemp), 0, 1), ifelse(strIsEmpty(@miuiTableDesc), @miuiTableTemp, @miuiTableDesc + ' ' + @miuiTableTemp), '')" const="false"/>
    <Var name="miuiTableCat" expression="ifelse(#hasMiuiWeatherTable }} 0, ifelse(#miuiTableType == 0, 1, ifelse(#miuiTableType == 1 || #miuiTableType == 2, 2, ifelse((#miuiTableType }}= 4 ** #miuiTableType {{= 11) || #miuiTableType == 22, 3, ifelse((#miuiTableType }}= 12 ** #miuiTableType {{= 17) || #miuiTableType == 25, 4, 5)))), 0)" const="false"/>
    <Var name="miuiActualWeather" type="string" expression="ifelse(#hasMiuiWeather }} 0 ** ifelse(strIsEmpty(@miuiWeatherTemp), 0, 1), ifelse(strIsEmpty(@miuiWeatherDesc), @miuiWeatherTemp, @miuiWeatherDesc + ' ' + @miuiWeatherTemp), '')" const="false"/>
    <Var name="miuiActualCat" expression="ifelse(#hasMiuiWeather }} 0, ifelse(#miuiWeatherType == 0, 1, ifelse(#miuiWeatherType == 1 || #miuiWeatherType == 2, 2, ifelse((#miuiWeatherType }}= 4 ** #miuiWeatherType {{= 11) || #miuiWeatherType == 22, 3, ifelse((#miuiWeatherType }}= 12 ** #miuiWeatherType {{= 17) || #miuiWeatherType == 25, 4, 5)))), 0)" const="false"/>
    <Var name="miuiFallbackWeather" type="string" expression="ifelse(strIsEmpty(@miuiTableWeather), @miuiActualWeather, @miuiTableWeather)" const="false"/>
    <Var name="miuiFallbackCat" expression="ifelse(strIsEmpty(@miuiTableWeather), #miuiActualCat, #miuiTableCat)" const="false"/>
    <Var name="effEnvWeather" type="string" expression="ifelse(strIsEmpty(@envWeatherText), @miuiFallbackWeather, @envWeatherText)" const="false"/>
    <Var name="effEnvCat" expression="ifelse(#envWeatherCat }} 0, #envWeatherCat, ifelse(strIsEmpty(@effEnvWeather), 0, #miuiFallbackCat))" const="false"/>
    <Var name="envWeatherColorSafe" type="string" expression="ifelse(strIsEmpty(@envWeatherColor), '#F2FFFFFF', @envWeatherColor)" const="false"/>

    <Var name="showEnvCarousel" expression="#envMode }} 0 ** ifelse(strIsEmpty(@envDateText), 0, 1) ** #anyConfirmWait == 0 ** #isBusy == 0 ** #isArmed == 1" const="false"/>
    <Var name="hasWeatherFrame" expression="#showEnvCarousel == 1 ** #envMode == 2 ** ifelse(strIsEmpty(@effEnvWeather), 0, 1)" const="false"/>
    <Var name="carouselCount" expression="ifelse(#showEnvCarousel == 0, 1, ifelse(#hasWeatherFrame == 1, 3, 2))" const="false"/>
    <Var name="carouselTick" expression="max(0, ifelse(#time_sys }} 0, int(#time_sys / 4000), int(#second / 4)) + #manualEnvStep)" const="false"/>
    <Var name="carouselSlot" expression="ifelse(#carouselCount {{= 1, 0, #carouselTick - int(#carouselTick / #carouselCount) * #carouselCount)" const="false"/>

    <!-- Full-Size 74% Vehicle Showcase Stage (never shrunk by calendar/weather) -->
    <Var name="carFitScale" expression="ifelse(#carImg.bmp_width }} 0 ** #carImg.bmp_height }} 0, min(1.65, min((#panelW * 0.74) / #carImg.bmp_width, max(120, #dockY - 166) / #carImg.bmp_height)), 1)" const="false"/>
    <Var name="carDrawnW" expression="ifelse(#carImg.bmp_width }} 0, #carImg.bmp_width * #carFitScale, #panelW * 0.74)" const="false"/>
    <Var name="carCenterX" expression="#panelX + (#panelW * 0.52)" const="false"/>
    <Var name="aodCarScale" expression="ifelse(#aodCarImg.bmp_width }} 0 ** #aodCarImg.bmp_height }} 0, min(1.55, min((#panelW * 0.66) / #aodCarImg.bmp_width, 196 / #aodCarImg.bmp_height)), 1)" const="false"/>

    <ExternalCommands>
        <Trigger action="init,resume,exitAod">
            <VariableCommand name="inAod" expression="0" type="number"/>
            <VariableCommand name="manualEnvStep" expression="0" type="number"/>
            <VariableCommand name="actionQuery" expression="''" type="string"/>
            <AnimationCommand target="framerateAni" command="play"/>
            <BinderCommand name="stateProvider" command="refresh"/>
            <BinderCommand name="visualProvider" command="refresh"/>
            <BinderCommand name="iconsProvider" command="refresh"/>
            <BinderCommand name="faceProvider" command="refresh"/>
            <BinderCommand name="miuiWeatherTableProvider" command="refresh"/>
            <BinderCommand name="miuiWeatherProvider" command="refresh"/>
            <ExternCommand command="__requestUpdate"/>
        </Trigger>
        <Trigger action="enterAod,pause">
            <VariableCommand name="inAod" expression="1" type="number"/>
            <MultiCommand condition="#faceState == 1">
                <VariableCommand name="actionQuery" expression="'?op=' + 'aod_enter'" type="string"/>
                <BinderCommand name="actionProvider" command="refresh"/>
            </MultiCommand>
            <ExternCommand command="__requestUpdate"/>
        </Trigger>
    </ExternalCommands>

    <VariableBinders>
        <ContentProviderBinder
            name="stateProvider"
            uri="content://com.otrong.carcontrol.phone.rearscreen/state"
            columns="title,aod_title,hero,subtitle,aod_subtitle,subtitle_color,multi_switch,armed,busy,show_btn_bg,slot0_visible,slot1_visible,slot2_visible,slot3_visible,slot0_state,slot1_state,slot2_state,slot3_state,env_mode,env_date,env_weather,env_weather_cat,env_weather_color"
            countName="hasState">
            <Variable name="carTitle" type="string" column="title" row="0"/>
            <Variable name="aodTitle" type="string" column="aod_title" row="0"/>
            <Variable name="heroText" type="string" column="hero" row="0"/>
            <Variable name="subtitleText" type="string" column="subtitle" row="0"/>
            <Variable name="aodSubtitleText" type="string" column="aod_subtitle" row="0"/>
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
            <Variable name="envMode" type="int" column="env_mode" row="0"/>
            <Variable name="envDateText" type="string" column="env_date" row="0"/>
            <Variable name="envWeatherText" type="string" column="env_weather" row="0"/>
            <Variable name="envWeatherCat" type="int" column="env_weather_cat" row="0"/>
            <Variable name="envWeatherColor" type="string" column="env_weather_color" row="0"/>
            <Trigger>
                <AnimationCommand target="framerateAni" command="play"/>
                <ExternCommand command="__requestUpdate"/>
            </Trigger>
        </ContentProviderBinder>

        <ContentProviderBinder
            name="miuiWeatherTableProvider"
            uri="content://weather/weather"
            columns="description,temperature,weather_type"
            countName="hasMiuiWeatherTable">
            <Variable name="miuiTableDesc" type="string" column="description" row="0"/>
            <Variable name="miuiTableTemp" type="string" column="temperature" row="0"/>
            <Variable name="miuiTableType" type="int" column="weather_type" row="0"/>
            <Trigger>
                <AnimationCommand target="framerateAni" command="play"/>
                <ExternCommand command="__requestUpdate"/>
            </Trigger>
        </ContentProviderBinder>

        <ContentProviderBinder
            name="miuiWeatherProvider"
            uri="content://weather/actualWeatherData/1"
            columns="description,temperature,weather_type"
            countName="hasMiuiWeather">
            <Variable name="miuiWeatherDesc" type="string" column="description" row="0"/>
            <Variable name="miuiWeatherTemp" type="string" column="temperature" row="0"/>
            <Variable name="miuiWeatherType" type="int" column="weather_type" row="0"/>
            <Trigger>
                <AnimationCommand target="framerateAni" command="play"/>
                <ExternCommand command="__requestUpdate"/>
            </Trigger>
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
            <Trigger>
                <AnimationCommand target="framerateAni" command="play"/>
                <ExternCommand command="__requestUpdate"/>
            </Trigger>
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
            <Trigger>
                <AnimationCommand target="framerateAni" command="play"/>
                <ExternCommand command="__requestUpdate"/>
            </Trigger>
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
            <Trigger>
                <AnimationCommand target="framerateAni" command="play"/>
                <ExternCommand command="__requestUpdate"/>
            </Trigger>
        </ContentProviderBinder>

        <ContentProviderBinder
            name="actionProvider"
            uriExp="'content://com.otrong.carcontrol.phone.rearscreen/action' + @actionQuery"
            columns="ack"
            queryAtStart="false">
            <Variable name="lastActionAck" type="int" column="ack" row="0"/>
            <Trigger>
                <VariableCommand name="actionQuery" expression="''" type="string"/>
                <AnimationCommand target="framerateAni" command="play"/>
                <BinderCommand name="stateProvider" command="refresh"/>
                <BinderCommand name="visualProvider" command="refresh"/>
                <BinderCommand name="iconsProvider" command="refresh"/>
                <BinderCommand name="faceProvider" command="refresh"/>
                <ExternCommand command="__requestUpdate"/>
            </Trigger>
        </ContentProviderBinder>

        <BroadcastBinder
            name="pushBinder"
            action="com.otrong.carcontrol.phone.ACTION_REAR_MAML_REFRESH">
            <Variable name="refreshTarget" type="string" extra="target"/>
            <Trigger>
                <AnimationCommand target="framerateAni" command="play"/>
                <BinderCommand name="stateProvider" command="refresh"
                    condition="strIsEmpty(@refreshTarget) || eqs(@refreshTarget, 'all') || eqs(@refreshTarget, 'state')"/>
                <BinderCommand name="visualProvider" command="refresh"
                    condition="strIsEmpty(@refreshTarget) || eqs(@refreshTarget, 'all') || eqs(@refreshTarget, 'visuals')"/>
                <BinderCommand name="iconsProvider" command="refresh"
                    condition="strIsEmpty(@refreshTarget) || eqs(@refreshTarget, 'all') || eqs(@refreshTarget, 'icons')"/>
                <BinderCommand name="faceProvider" command="refresh"
                    condition="strIsEmpty(@refreshTarget) || eqs(@refreshTarget, 'all') || eqs(@refreshTarget, 'face')"/>
                <BinderCommand name="miuiWeatherTableProvider" command="refresh"
                    condition="strIsEmpty(@refreshTarget) || eqs(@refreshTarget, 'all') || eqs(@refreshTarget, 'state')"/>
                <BinderCommand name="miuiWeatherProvider" command="refresh"
                    condition="strIsEmpty(@refreshTarget) || eqs(@refreshTarget, 'all') || eqs(@refreshTarget, 'state')"/>
                <ExternCommand command="__requestUpdate"/>
            </Trigger>
        </BroadcastBinder>
    </VariableBinders>

    <!-- 1. Base Backdrop & Dual-Camera EV/Fuel Neon Rings (33.0% strip for 1:1 circularity) -->
    <Rectangle x="0" y="0" w="#sw" h="#sh" fillColor="#FF05070B"/>
    <Image x="0" y="0" w="#sw" h="#sh" srcType="BitmapVar" src="bgBmp"
        visibility="#hasBg == 1 ** #inAod == 0"/>
    <Image x="0" y="0" w="#ringsStripW" h="#sh" srcType="BitmapVar" src="ringsBmp"
        visibility="#hasRings == 1 ** #inAod == 0"/>
    <Image x="0" y="0" w="#ringsStripW" h="#sh" srcType="BitmapVar" src="aodRingsBmp"
        visibility="#hasRings == 1 ** #inAod == 1"/>

    <!-- 2. Screen-On Interactive Cockpit (Right 69.7% Safe Area) -->
    <Group visibility="#inAod == 0">
        <!-- Vehicle Title & Multi-Vehicle Switch Capsule Hotspot -->
        <Rectangle x="#panelX + 12" y="16" w="max(168, min(312, #panelW - 182))" h="44"
            cornerRadius="22" fillColor="#1FFFFFFF" visibility="#multiSwitch == 1 ** #showBtnBg == 1"/>
        <Text x="#panelX + ifelse(#multiSwitch == 1 ** #showBtnBg == 1, 24, 20)" y="24"
            w="max(120, #panelW - 186)" ellipsis="true" size="28" color="#EBFFFFFF"
            bold="true" multiLine="false" textExp="ifelse(strIsEmpty(@carTitle), '口袋车控', @carTitle)"/>
        <Button x="#panelX + 8" y="12" w="max(176, #panelW - 170)" h="56"
            visibility="#multiSwitch == 1" alignChildren="false">
            <Triggers>
                <Trigger action="up">
                    <VariableCommand name="actionQuery" expression="'?op=switch_vehicle'" type="string"/>
                    <BinderCommand name="actionProvider" command="refresh"/>
                    <AnimationCommand target="framerateAni" command="play"/>
                </Trigger>
            </Triggers>
        </Button>

        <!-- Hero Range / Energy Telemetry -->
        <Text x="#panelX + 20" y="62" w="max(160, #panelW - 140)" ellipsis="true" size="44" color="#FFFFFFFF"
            bold="true" multiLine="false" textExp="ifelse(strIsEmpty(@heroText), '--', @heroText)"/>

        <!-- Status / 4s Segmented Carousel Row (Vehicle Status <-> Calendar/Lunar <-> Live Weather) -->
        <Text x="#panelX + 20" y="118" w="max(120, #panelW - #statusRightPad)" ellipsis="true" size="25" color="@subColorSafe"
            multiLine="false" visibility="#anyConfirmWait == 0 ** #carouselSlot == 0"
            textExp="ifelse(strIsEmpty(@subtitleText), '轻点刷新同步车况', @subtitleText)"/>

        <Text x="#panelX + 20" y="118" w="max(120, #panelW - #statusRightPad)" ellipsis="true" size="25" color="#E6FFFFFF"
            multiLine="false" visibility="#anyConfirmWait == 0 ** #carouselSlot == 1"
            textExp="@envDateText"/>

        <Group visibility="#anyConfirmWait == 0 ** #carouselSlot == 2">
            <Image x="#panelX + 31" y="131" align="center" alignV="center"
                w="24" h="24" src="assets/ic_weather_clear.png" visibility="#effEnvCat == 1"/>
            <Image x="#panelX + 31" y="131" align="center" alignV="center"
                w="24" h="24" src="assets/ic_weather_cloudy.png" visibility="#effEnvCat == 2"/>
            <Image x="#panelX + 31" y="131" align="center" alignV="center"
                w="24" h="24" src="assets/ic_weather_rain.png" visibility="#effEnvCat == 3"/>
            <Image x="#panelX + 31" y="131" align="center" alignV="center"
                w="24" h="24" src="assets/ic_weather_snow.png" visibility="#effEnvCat == 4"/>
            <Image x="#panelX + 31" y="131" align="center" alignV="center"
                w="24" h="24" src="assets/ic_weather_haze.png" visibility="#effEnvCat == 5"/>

            <Text x="#panelX + ifelse(#effEnvCat }} 0, 49, 20)" y="118"
                w="max(96, #panelW - #statusRightPad - ifelse(#effEnvCat }} 0, 29, 0))" ellipsis="true"
                size="25" color="@envWeatherColorSafe" bold="true" multiLine="false"
                textExp="@effEnvWeather"/>
        </Group>

        <Text x="#panelX + 20" y="118" w="max(120, #panelW - #statusRightPad)" ellipsis="true" size="25" color="#FFFFD166"
            bold="true" multiLine="false" visibility="#anyConfirmWait == 1"
            textExp="ifelse(strIsEmpty(@subtitleText), '再点一次确认', @subtitleText)"/>

        <!-- Tap Subtitle Area to Manually Step Carousel Frame -->
        <Button x="#panelX + 12" y="106" w="max(120, #panelW - #statusRightPad)" h="52"
            visibility="#carouselCount }} 1" alignChildren="false">
            <Triggers>
                <Trigger action="up">
                    <AnimationCommand target="framerateAni" command="play"/>
                    <VariableCommand name="manualEnvStep" expression="#manualEnvStep + 1" type="number"/>
                    <ExternCommand command="__requestUpdate"/>
                </Trigger>
            </Triggers>
        </Button>

        <!-- Dedicated Row-3 Multi-Vehicle Switch Button (outside top-edge system gesture zone) -->
        <Group visibility="#multiSwitch == 1">
            <Rectangle x="#sw - 138" y="110" w="52" h="46" cornerRadius="23"
                fillColor="#24FFFFFF" visibility="#showBtnBg == 1"/>
            <Image x="#sw - 112" y="133" align="center" alignV="center"
                w="26" h="26" src="assets/ic_switch_car.png"/>
            <Button x="#sw - 144" y="104" w="58" h="58" alignChildren="false">
                <Triggers>
                    <Trigger action="up">
                        <VariableCommand name="actionQuery" expression="'?op=switch_vehicle'" type="string"/>
                        <BinderCommand name="actionProvider" command="refresh"/>
                        <AnimationCommand target="framerateAni" command="play"/>
                    </Trigger>
                </Triggers>
            </Button>
        </Group>

        <Group>
            <Rectangle x="#sw - 78" y="110" w="52" h="46" cornerRadius="23"
                fillColor="#24FFFFFF" visibility="#showBtnBg == 1"/>
            <Image x="#sw - 52" y="133" align="center" alignV="center"
                w="26" h="26" src="assets/ic_refresh.png"/>
            <Button x="#sw - 86" y="104" w="68" h="58" alignChildren="false">
                <Triggers>
                    <Trigger action="up">
                        <VariableCommand name="actionQuery" expression="'?op=refresh'" type="string"/>
                        <BinderCommand name="actionProvider" command="refresh"/>
                        <AnimationCommand target="framerateAni" command="play"/>
                    </Trigger>
                </Triggers>
            </Button>
        </Group>

        <!-- Full-Size Aspect-Ratio-Preserving Vehicle Showcase Stage -->
        <Image name="carImg" x="#carCenterX" y="#dockY - 12" align="center" alignV="bottom"
            w="#carDrawnW"
            h="ifelse(#carImg.bmp_height }} 0, #carImg.bmp_height * #carFitScale, 180)"
            srcType="BitmapVar" src="carBmp" visibility="#hasCar == 1"/>
{slots_xml}
    </Group>

    <!-- 3. Always-On Display (AOD) Minimalist Low-Power Layer -->
    <Group visibility="#inAod == 1">
        <Image name="aodCarImg" x="#panelX + (#panelW * 0.5)" y="#sh * 0.44" align="center" alignV="center"
            w="ifelse(#aodCarImg.bmp_width }} 0, #aodCarImg.bmp_width * #aodCarScale, #panelW * 0.60)"
            h="ifelse(#aodCarImg.bmp_height }} 0, #aodCarImg.bmp_height * #aodCarScale, 168)"
            srcType="BitmapVar" src="carBmp" alpha="196" visibility="#hasCar == 1"/>
        <Text x="#panelX + (#panelW * 0.5)" y="#sh - 178" align="center" w="max(160, #panelW - 40)" ellipsis="true"
            size="28" color="#B0FFFFFF" bold="true" multiLine="false"
            textExp="ifelse(strIsEmpty(@aodTitle), '口袋车控', @aodTitle)"/>
        <Text x="#panelX + (#panelW * 0.5)" y="#sh - 136" align="center" w="max(160, #panelW - 40)" ellipsis="true"
            size="42" color="#E0FFFFFF" bold="true" multiLine="false"
            textExp="ifelse(strIsEmpty(@heroText), '--', @heroText)"/>
        <Text x="#panelX + (#panelW * 0.5)" y="#sh - 80" align="center" w="max(160, #panelW - 40)" ellipsis="true"
            size="23" color="#88FFFFFF" multiLine="false"
            textExp="ifelse(strIsEmpty(@aodSubtitleText), ifelse(strIsEmpty(@subtitleText), '', @subtitleText), @aodSubtitleText)"/>
    </Group>

    <!-- 4. Rear-Camera Face Recognition Modal Layer -->
    <Group visibility="#faceState }} 0 ** #inAod == 0">
        <!-- Touch-absorbing backdrop over right panel -->
        <Button x="#panelX + 8" y="14" w="max(180, #panelW - 20)" h="max(180, #sh - 28)"
            alignChildren="false" interceptTouch="true"/>
        <Rectangle x="#panelX + 14" y="20" w="max(180, #panelW - 32)" h="max(180, #sh - 40)"
            cornerRadius="36" fillColor="#F2101722"/>

        <Image x="#panelX + (#panelW * 0.5)" y="142" align="center" alignV="center"
            w="116" h="116" src="assets/ic_face_scan.png" visibility="#faceState == 1"/>
        <Image x="#panelX + (#panelW * 0.5)" y="142" align="center" alignV="center"
            w="116" h="116" src="assets/ic_face_ok.png" visibility="#faceState == 2"/>
        <Image x="#panelX + (#panelW * 0.5)" y="142" align="center" alignV="center"
            w="116" h="116" src="assets/ic_face_err.png" visibility="#faceState }}= 3"/>

        <Text x="#panelX + (#panelW * 0.5)" y="232" align="center" w="max(180, #panelW - 64)" ellipsis="true"
            size="34" color="#FFFFFFFF" bold="true" multiLine="false"
            textExp="ifelse(strIsEmpty(@faceTitle), '请注视后置镜头', @faceTitle)"/>
        <Text x="#panelX + (#panelW * 0.5)" y="282" align="center" w="max(180, #panelW - 64)" ellipsis="true"
            size="24" color="#B8FFFFFF" multiLine="false"
            textExp="ifelse(strIsEmpty(@faceHint), '验证面部后继续执行控车指令', @faceHint)"/>

        <!-- Single-button Cancel (Scanning / Non-retryable states) -->
        <Group visibility="#faceCanRetry == 0">
            <Rectangle x="#panelX + (#panelW * 0.5) - 110" y="#sh - 138" w="220" h="82"
                cornerRadius="41" fillColor="#26FFFFFF"/>
            <Text x="#panelX + (#panelW * 0.5)" y="#sh - 97" align="center" alignV="center"
                size="27" color="#E8FFFFFF" bold="true" textExp="'取消'"/>
            <Button x="#panelX + (#panelW * 0.5) - 118" y="#sh - 146" w="236" h="98" alignChildren="false">
                <Triggers>
                    <Trigger action="up">
                        <VariableCommand name="actionQuery" expression="'?op=face_cancel'" type="string"/>
                        <BinderCommand name="actionProvider" command="refresh"/>
                        <AnimationCommand target="framerateAni" command="play"/>
                    </Trigger>
                </Triggers>
            </Button>
        </Group>

        <!-- Dual-button Retry + Cancel (Failure / Timeout states) -->
        <Group visibility="#faceCanRetry == 1">
            <Rectangle x="#panelX + (#panelW * 0.5) - 216" y="#sh - 138" w="200" h="82"
                cornerRadius="41" fillColor="#26FFFFFF"/>
            <Text x="#panelX + (#panelW * 0.5) - 116" y="#sh - 97" align="center" alignV="center"
                size="27" color="#E8FFFFFF" bold="true" textExp="'取消'"/>
            <Button x="#panelX + (#panelW * 0.5) - 224" y="#sh - 146" w="216" h="98" alignChildren="false">
                <Triggers>
                    <Trigger action="up">
                        <VariableCommand name="actionQuery" expression="'?op=face_cancel'" type="string"/>
                        <BinderCommand name="actionProvider" command="refresh"/>
                        <AnimationCommand target="framerateAni" command="play"/>
                    </Trigger>
                </Triggers>
            </Button>

            <Rectangle x="#panelX + (#panelW * 0.5) + 16" y="#sh - 138" w="200" h="82"
                cornerRadius="41" fillColor="#DF256FF0"/>
            <Text x="#panelX + (#panelW * 0.5) + 116" y="#sh - 97" align="center" alignV="center"
                size="27" color="#FFFFFFFF" bold="true" textExp="'重试验证'"/>
            <Button x="#panelX + (#panelW * 0.5) + 8" y="#sh - 146" w="216" h="98" alignChildren="false">
                <Triggers>
                    <Trigger action="up">
                        <VariableCommand name="actionQuery" expression="'?op=face_retry'" type="string"/>
                        <BinderCommand name="actionProvider" command="refresh"/>
                        <AnimationCommand target="framerateAni" command="play"/>
                    </Trigger>
                </Triggers>
            </Button>
        </Group>
    </Group>
</Widget>
"""
    root = ET.fromstring(manifest)
    assert_valid_maml_dom(root)
    return manifest


def build_strings_xml() -> str:
    xml = """<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="app_name">口袋车控</string>
    <string name="card_desc">小米妙享背屏座驾中控与后摄人脸安全识别</string>
</resources>
"""
    ET.fromstring(xml)
    return xml


def save_png_bytes(img: Image.Image, indexed: bool = False) -> bytes:
    out = io.BytesIO()
    if indexed:
        quant = img.convert("RGB").quantize(colors=96, method=Image.Quantize.MEDIANCUT)
        quant.save(out, format="PNG", optimize=True, compress_level=9)
    else:
        img.save(out, format="PNG", optimize=True, compress_level=9)
    return out.getvalue()


def make_refresh_icon() -> bytes:
    s = 96
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    pad = 16
    d.arc([pad, pad, s - pad, s - pad], start=35, end=315, fill=(255, 255, 255, 240), width=10)
    d.polygon([(74, 14), (86, 38), (58, 36)], fill=(255, 255, 255, 240))
    img = img.resize((48, 48), Image.Resampling.LANCZOS)
    return save_png_bytes(img)


def make_switch_car_icon() -> bytes:
    s = 96
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    c = (255, 255, 255, 242)
    d.line([(18, 33), (70, 33)], fill=c, width=9)
    d.polygon([(62, 18), (82, 33), (62, 48)], fill=c)
    d.line([(26, 63), (78, 63)], fill=c, width=9)
    d.polygon([(34, 48), (14, 63), (34, 78)], fill=c)
    img = img.resize((48, 48), Image.Resampling.LANCZOS)
    return save_png_bytes(img)


def make_weather_icon(kind: str) -> bytes:
    s = 96
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    cx, cy = 48, 48
    if kind == "clear":
        c = (251, 191, 36, 255)
        d.ellipse([cx - 18, cy - 18, cx + 18, cy + 18], fill=c)
        for i in range(8):
            rad = (math.pi * 0.25) * i
            x0 = cx + math.cos(rad) * 26
            y0 = cy + math.sin(rad) * 26
            x1 = cx + math.cos(rad) * 37
            y1 = cy + math.sin(rad) * 37
            d.line([(x0, y0), (x1, y1)], fill=c, width=7)
    elif kind == "cloudy":
        c = (203, 213, 225, 255)
        d.ellipse([16, 38, 48, 70], fill=c)
        d.ellipse([32, 24, 70, 62], fill=c)
        d.ellipse([54, 40, 82, 68], fill=c)
        d.rectangle([30, 46, 68, 69], fill=c)
    elif kind == "rain":
        c_cloud = (148, 197, 255, 255)
        c_drop = (96, 165, 250, 255)
        d.ellipse([16, 24, 46, 54], fill=c_cloud)
        d.ellipse([30, 12, 66, 48], fill=c_cloud)
        d.ellipse([50, 26, 78, 54], fill=c_cloud)
        d.rectangle([28, 32, 66, 53], fill=c_cloud)
        d.line([(36, 62), (28, 82)], fill=c_drop, width=7)
        d.line([(60, 62), (52, 82)], fill=c_drop, width=7)
    elif kind == "snow":
        c = (103, 232, 249, 255)
        for i in range(3):
            rad = (math.pi / 3.0) * i
            dx = math.cos(rad) * 32
            dy = math.sin(rad) * 32
            d.line([(cx - dx, cy - dy), (cx + dx, cy + dy)], fill=c, width=7)
        d.ellipse([cx - 6, cy - 6, cx + 6, cy + 6], fill=c)
    else:
        c = (252, 211, 77, 255)
        d.rounded_rectangle([14, 24, 78, 32], radius=4, fill=c)
        d.rounded_rectangle([10, 44, 86, 52], radius=4, fill=c)
        d.rounded_rectangle([20, 64, 82, 72], radius=4, fill=c)
    img = img.resize((48, 48), Image.Resampling.LANCZOS)
    return save_png_bytes(img)


def make_face_icon(color_rgba, symbol: str) -> bytes:
    s = 192
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    c = color_rgba
    w = 12
    m = 26
    bl = 34
    corners = [
        [(m, m + bl), (m, m), (m + bl, m)],
        [(s - m - bl, m), (s - m, m), (s - m, m + bl)],
        [(m, s - m - bl), (m, s - m), (m + bl, s - m)],
        [(s - m - bl, s - m), (s - m, s - m), (s - m, s - m - bl)],
    ]
    for pts in corners:
        d.line(pts, fill=c, width=w, joint="curve")

    if symbol == "scan":
        d.ellipse([66, 68, 82, 84], fill=c)
        d.ellipse([110, 68, 126, 84], fill=c)
        d.arc([68, 86, 124, 132], start=20, end=160, fill=c, width=10)
    elif symbol == "ok":
        d.line([(56, 98), (86, 128), (138, 70)], fill=c, width=14, joint="curve")
    else:
        d.line([(96, 60), (96, 108)], fill=c, width=14)
        d.ellipse([88, 124, 104, 140], fill=c)

    img = img.resize((96, 96), Image.Resampling.LANCZOS)
    return save_png_bytes(img)


def make_card_icon_png() -> bytes:
    s = 256
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rounded_rectangle([12, 12, s - 12, s - 12], radius=60, fill=(14, 23, 38, 255))
    d.rounded_rectangle([20, 20, s - 20, s - 20], radius=54, outline=(56, 128, 246, 180), width=4)

    d.polygon([(64, 136), (92, 92), (164, 92), (192, 136)], fill=(89, 156, 255, 255))
    d.rounded_rectangle([44, 128, 212, 174], radius=22, fill=(236, 244, 255, 255))
    d.ellipse([64, 154, 104, 194], fill=(24, 34, 52, 255))
    d.ellipse([74, 164, 94, 184], fill=(45, 212, 191, 255))
    d.ellipse([152, 154, 192, 194], fill=(24, 34, 52, 255))
    d.ellipse([162, 164, 182, 184], fill=(45, 212, 191, 255))
    img = img.resize((128, 128), Image.Resampling.LANCZOS)
    return save_png_bytes(img)


def make_preview_png(dark: bool) -> bytes:
    w, h = 976, 596
    bg = (11, 17, 28) if dark else (234, 241, 250)
    panel_glow = (20, 36, 62) if dark else (216, 229, 247)
    img = Image.new("RGB", (w, h), bg)
    d = ImageDraw.Draw(img)

    d.rounded_rectangle([int(w * 0.29), 18, w - 18, h - 18], radius=44, fill=panel_glow)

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

    d.ellipse([px, 134, px + 22, 156], fill=(251, 191, 36))
    d.rounded_rectangle([px + 30, 136, px + 236, 156], radius=10, fill=(45, 212, 191))

    top_pill_fill = (32, 46, 68) if dark else (204, 218, 238)
    d.rounded_rectangle([w - 196, 30, w - 42, 66], radius=18, fill=top_pill_fill)
    d.ellipse([w - 110, 39, w - 92, 57], fill=(251, 191, 36))
    d.rounded_rectangle([w - 84, 42, w - 54, 54], radius=6, fill=ink)

    car_cx = px + 314
    car_y = 358
    car_body = (226, 236, 248) if dark else (48, 76, 122)
    car_glass = (54, 82, 124) if dark else (176, 200, 232)
    d.polygon([
        (car_cx - 146, car_y - 34),
        (car_cx - 78, car_y - 88),
        (car_cx + 68, car_y - 88),
        (car_cx + 152, car_y - 34),
    ], fill=car_glass)
    d.rounded_rectangle([car_cx - 198, car_y - 42, car_cx + 198, car_y + 18], radius=26, fill=car_body)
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
    fixed_dt = (2027, 1, 1, 0, 0, 0)
    entries = [
        ("manifest.xml", build_manifest_xml().encode("utf-8")),
        ("strings/strings.xml", build_strings_xml().encode("utf-8")),
        ("assets/ic_refresh.png", make_refresh_icon()),
        ("assets/ic_switch_car.png", make_switch_car_icon()),
        ("assets/ic_weather_clear.png", make_weather_icon("clear")),
        ("assets/ic_weather_cloudy.png", make_weather_icon("cloudy")),
        ("assets/ic_weather_rain.png", make_weather_icon("rain")),
        ("assets/ic_weather_snow.png", make_weather_icon("snow")),
        ("assets/ic_weather_haze.png", make_weather_icon("haze")),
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
