// SPDX-License-Identifier: GPL-3.0-or-later
import './ui/style.css'
import { type Detector, loadDetector } from './detect/model'
import { session } from './state'
import { showCamera } from './screens/camera'
import { showCorners } from './screens/corners'
import { showEdit } from './screens/edit'
import { showMakePdf } from './screens/makePdf'
import { showPages } from './screens/pages'

const root = document.getElementById('app')!
let leave: () => void = () => {}
let detector: Promise<Detector> | undefined
const go = (f: () => () => void) => { leave(); leave = f() }

const camera = () => go(() => showCamera(root, { done: pages, close: () => { if (session.pages.length) pages() }, detector: (detector ??= loadDetector()) }))
const pages = () => go(() => showPages(root, { add: camera, edit, leave: camera, makePdf: () => showMakePdf(root) }))
const edit = (i: number) => go(() => showEdit(root, session.pages[i], { done: pages, corners: () => corners(i), index: i, count: session.pages.length }))
const corners = (i: number) => go(() => showCorners(root, session.pages[i], () => edit(i)))

// Pages live only in memory: closing the tab loses them, so the browser asks first.
addEventListener('beforeunload', (e) => { if (session.pages.length) e.preventDefault() })
camera()

// Offline support: the worker only exists in the production build.
if (import.meta.env.PROD && 'serviceWorker' in navigator) void navigator.serviceWorker.register(import.meta.env.BASE_URL + 'sw.js', { scope: import.meta.env.BASE_URL })
