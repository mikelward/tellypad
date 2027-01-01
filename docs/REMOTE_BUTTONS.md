# Remote buttons

How remote shortcut buttons work with Tellypad, especially on a Google TV Streamer.

## Recommended split on Google TV Streamer

A streaming box (Google TV Streamer, Chromecast with Google TV, Nvidia Shield, etc.) has no HDMI
inputs of its own, and Android restricts HDMI-CEC (`HDMI_CEC`) and IR blasting to system apps.
Third-party apps cannot switch the TV's HDMI input from a streaming box.

Use the two layers together:

- **HDMI input switching → Star (customizable) button, handled by Google TV**
  1. Keep Google's stock launcher (`com.google.android.apps.tv.launcherx`) **enabled**. Disabling
     it over ADB removes *Customizable button* from TV settings and breaks the Star button, because
     Google TV's customizable-button handler lives inside that package. Use Tellypad's **Home
     button** setting (under *Tellypad settings → Remote and headphones*) instead of disabling
     Google's launcher.
  2. If you previously disabled Google's launcher over ADB, re-enable it:
     ```bash
     adb shell pm enable com.google.android.apps.tv.launcherx
     ```
  3. On the TV, open *TV settings → Remotes & Accessories → Set up remote buttons → Customizable
     button* (or hold the Star button) and assign it to **Switch input** so the remote switches
     your TV's HDMI inputs directly over IR/CEC.

- **Tellypad actions → other shortcut buttons (e.g. YouTube or Netflix), handled by Tellypad**
  1. Open *Tellypad settings → Remote and headphones → Button shortcuts*.
  2. Choose **Add shortcut**, press the remote button you want to assign, and choose an action:
     - **Switch profile**: opens Tellypad and cycles to the next household profile (wrapping
       around), showing a brief confirmation toast (or opens **Profiles** settings if only one
       profile exists).
     - **Add to Watch later**: saves the currently focused item on Home, or what's currently
       playing in another app when **Remember what I watch** (notification access) is on.

## Reserved buttons

To make sure you can never trap yourself or break core TV controls, Tellypad refuses to remap the
arrow keys, OK/Enter, Back/Escape, Home, Power/Sleep/Wake, Volume/Mute, and Mic/Assistant buttons.

## Built-in Google TVs

On a TV with Google TV built in (Sony, TCL, Hisense, etc.), the TV's own remote already has an
Input button, and the TV exposes HDMI inputs through Android's `TvInputManager`. Tellypad does not
currently remap an HDMI input action for built-in TVs; on streaming boxes, the Star button split
above is the reliable path.

## Privacy

Button shortcuts use Tellypad's existing accessibility service (`flagRequestFilterKeyEvents`,
`canRetrieveWindowContent="false"`). Assigned shortcuts stay on this TV and do not sync. See
[`PRIVACY.md`](PRIVACY.md).
