// SPDX-License-Identifier: GPL-3.0-or-later
import './ui/style.css'
import { type Detector, loadDetector } from './detect/model'
import { session } from './state'
import { showCamera } from './screens/camera'
import { showCorners } from './screens/corners'
import { showEdit } from './screens/edit'
import { showExport } from './screens/exportSheet'
import { showPages } from './screens/pages'

const root = document.getElementById('app')!
let leave: () => void = () => {}
let detector: Promise<Detector> | undefined
const go = (f: () => () => void) => { leave(); leave = f() }

const camera = () => go(() => showCamera(root, { done: pages, close: () => { if (session.pages.length) pages() }, detector: (detector ??= loadDetector()) }))
const pages = () => go(() => showPages(root, { add: camera, detector: () => detector, edit, leave: camera, exportPages: () => showExport(root) }))
const edit = (i: number, side: 'front' | 'back' = 'front') => go(() => showEdit(root, session.pages[i], { done: pages, corners: (s) => corners(i, s), index: i, count: session.pages.length, side }))
const corners = (i: number, side: 'front' | 'back') => go(() => showCorners(root, session.pages[i], side, () => edit(i, side)))

// Pages live only in memory: closing the tab loses them, so the browser asks first.
addEventListener('beforeunload', (e) => { if (session.pages.length) e.preventDefault() })
camera()

// Offline support: the worker only exists in the production build.
if (import.meta.env.PROD && 'serviceWorker' in navigator) void navigator.serviceWorker.register(import.meta.env.BASE_URL + 'sw.js', { scope: import.meta.env.BASE_URL })
