import { test, expect, afterEach } from 'bun:test'
import worker from './worker.js'

const env = { CLIENT_ID: 'test', CLIENT_SECRET: 'server-only' }
const base = 'https://example.org'
const run = (path, init) => worker.fetch(new Request(base + path, init), env)
const original = globalThis.fetch
afterEach(() => { globalThis.fetch = original })

test('only publishes the public client ID', async () => {
  expect(await (await run('/client')).json()).toEqual({ client_id: 'test' })
})
test('rejects missing state and escapes callback parameters', async () => {
  expect((await run('/callback?code=abc')).status).toBe(400)
  const res = await run('/callback?state=' + 's'.repeat(43) + '&code=%22%3E%3Cscript%3E')
  expect(res.headers.get('Cache-Control')).toBe('no-store')
  expect(await res.text()).toContain('&amp;code=%22%3E%3Cscript%3E')
})
test('only forwards expected grant fields to Google', async () => {
  globalThis.fetch = async (url, { body }) => {
    expect(url).toBe('https://oauth2.googleapis.com/token')
    expect(body.get('client_secret')).toBe(env.CLIENT_SECRET)
    expect(body.has('extra')).toBe(false)
    return Response.json({ ok: true })
  }
  const post = fields => run('/token', { method: 'POST', body: new URLSearchParams({client_id:'test', extra:'x', ...fields}) })
  const grant = { grant_type:'authorization_code', code:'abc', code_verifier:'w'.repeat(43) }
  expect((await post(grant)).status).toBe(400)
  expect((await post({...grant,redirect_uri:base+'/callback'})).status).toBe(200)
  expect((await post({grant_type:'refresh_token',refresh_token:'fake'})).status).toBe(200)
})
