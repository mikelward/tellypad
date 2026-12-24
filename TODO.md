# Tellypad roadmap

`SPEC.md` covers the first version. These are wanted, but come later.

## Home

- [ ] Reorder or hide sections in Tellypad's settings, such as putting the dock first.

## Profiles

- [ ] Add user profiles, each with its own Continue watching, dock and services. Find out
      whether Tellypad can follow the TV's own profiles instead of adding another set.
- [ ] Filter by age for each profile, using age ratings. Decide what happens to titles with no
      rating, how to lock it (such as a PIN), and what to do about apps, which open without
      any filter of ours.

## Recommendations

- [ ] Explore recommending what to watch: what to base it on, where it would go, and what
      would have to leave the TV.

## Audio device

- [ ] Show the battery level, on headphones that report it.
- [ ] List paired devices from the audio button, with a way into the TV's Bluetooth settings.
      Apps can't connect a device themselves, so first find out whether picking one can do
      more than open those settings.

## Search

- [ ] **Blocked:** put films and shows you own first. No known source says what you've bought
      on Apple TV, Prime Video or Google TV. Your own Plex or Jellyfin library may be possible
      sooner.
- [ ] Show IMDb, Rotten Tomatoes and Metacritic scores, as an option for people who add their
      own OMDb key. First check that OMDb's terms allow it. IMDb's own free data is for
      personal, non-commercial use and can't be republished, so Tellypad can't ship with it.
- [ ] Open titles directly in more services. Compare Watchmode with the Streaming Availability
      API, including cost.
- [ ] Show YouTube videos in the results, instead of only searching inside YouTube. Look at the
      YouTube Data API and its limits.

## Regions

- [ ] Let one app open in two regions, such as Netflix in the UK and the US. Tellyport allows
      one region per app today, so it has to change first.
- [ ] Show the progress of a region switch, with Cancel, in Tellypad instead of Tellyport's
      screen. Tellyport would have to report each step, and still be able to open the app from
      the background.
