# NOVA Talking Overlay

Static transparent overlay intended for a streaming app's Browser Source.

## URL parameters

| Parameter | Values | Default | Purpose |
|---|---|---|---|
| `character` | `boy`, `girl`, `panda` | `boy` | Avatar appearance |
| `bg` | `transparent`, `color`, `image` | `transparent` | Background mode |
| `color` | CSS color, e.g. `%2309243a` | `#09243a` | Solid background color |
| `image` | HTTPS image URL | none | Background image in image mode |
| `mic` | `0`, `1` | `0` | Preset animation or microphone-reactive mouth |
| `size` | `20`–`100` | `92` | Avatar size in viewport units |
| `flip` | `0`, `1` | `0` | Mirror avatar horizontally |

Examples:

- `/?character=girl&bg=transparent&mic=0&size=80`
- `/?character=boy&bg=color&color=%2309243a&mic=0`
- `/?character=panda&bg=image&image=https%3A%2F%2Fexample.com%2Fbg.jpg&mic=1&flip=1`

## Streaming setup

1. Deploy this directory as a static site with HTTPS.
2. Add its public HTTPS URL as a Browser Source.
3. Enable transparent background in the streaming app, if that option exists.
4. Set the source dimensions to match the stream canvas.
5. Start with `mic=0`. Microphone-reactive mode requires browser permission and may be blocked by some embedded browser sources. Tap or press Enter/Space on the Browser Source to request access. If the microphone disconnects, the overlay resets its mouth animation and can request access again.

Image backgrounds must be reachable through an HTTPS URL. A local Android gallery URI is not automatically accessible to a remote Browser Source.

## Deployment

The repository root contains `netlify.toml`, which publishes this directory. Connect the repository to a Netlify site and deploy the `main` branch. A public URL is available only after the hosting provider completes deployment; do not treat a Git commit as a live deployment.
