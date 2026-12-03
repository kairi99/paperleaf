// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.imaging.filters

/**
 * How a page is shown and exported. It is saved by name in `document.json`, so never rename a value; only add.
 * The filters themselves are applied to a copy, never to the saved original photo.
 */
enum class PageFilter { ORIGINAL, ENHANCE, LIGHTEN, ECO, BW, GREYSCALE }
