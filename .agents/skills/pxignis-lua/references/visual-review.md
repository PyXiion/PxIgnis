# Capture a model or scene in PxDev

Use the [workshop](pxdev-workbench.md) to render your test scene from a Minecraft client.

- For a model or block overlay, return `client:observe().image` from a workbench chunk. Look from the player's approach and use the free camera to inspect alignment, texture seams, or occlusion from another angle.
- For an animation or scene, record from before the trigger until the scene reaches its resting state. Watch at normal speed and inspect individual frames at transitions or contacts.
- For a sound cue, record the actual game audio and listen for timing and audibility. The presence of an audio track only confirms that the recorder wrote one.

Save artifacts outside the temporary environment. Use the [recorder recipe](pxdev-workbench.md#record-motion-or-sound) for video and audio.
