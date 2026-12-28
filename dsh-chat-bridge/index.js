// Localhost-Bruecke fuer "PC Steuerung": erlaubt dem Rust-Agenten, eine
// Chat-Nachricht in eine laufende DSH-Sitzung einzuspeisen.
// Nur 127.0.0.1, nur POST /prompt und GET /ping; kein Netzwerk nach aussen.
import http from 'node:http'
import { randomUUID } from 'node:crypto'

export const name = 'dsh-chat-bridge'
export const inject = ['sessionController']

const MAX_BODY = 64 * 1024
const MAX_TEXT = 8000
const SESSION_ID = /^[A-Za-z0-9_-]{1,128}$/

function reply(res, status, body) {
  if (res.headersSent || res.writableEnded || res.destroyed) {
    return
  }
  const text = JSON.stringify(body)
  res.writeHead(status, {
    'content-type': 'application/json; charset=utf-8',
    'content-length': Buffer.byteLength(text),
    'cache-control': 'no-store',
  })
  res.end(text)
}

function originAllowed(origin) {
  // Kein Origin-Header (curl, Server) oder ein lokaler Browser-Ursprung.
  if (!origin) {
    return true
  }
  try {
    const url = new URL(origin)
    return url.hostname === '127.0.0.1' || url.hostname === 'localhost'
  } catch {
    return false
  }
}

function readBody(req) {
  return new Promise((resolve, reject) => {
    let size = 0
    let tooLarge = false
    const chunks = []
    req.on('data', (chunk) => {
      if (tooLarge) {
        return
      }
      size += chunk.length
      if (size > MAX_BODY) {
        tooLarge = true
        chunks.length = 0
        reject(new Error('body too large'))
        return
      }
      chunks.push(chunk)
    })
    req.on('end', () => {
      if (!tooLarge) {
        resolve(Buffer.concat(chunks).toString('utf8'))
      }
    })
    req.on('error', (error) => {
      if (!tooLarge) {
        reject(error)
      }
    })
  })
}

export function apply(ctx, config) {
  const port = Number(config?.port ?? 17890)
  const server = http.createServer(async (req, res) => {
    try {
      if (!originAllowed(req.headers.origin)) {
        reply(res, 403, { detail: 'Origin nicht erlaubt' })
        return
      }
      if (req.method === 'GET' && req.url === '/ping') {
        reply(res, 200, { ok: true, app: 'dsh-chat-bridge' })
        return
      }
      if (req.method === 'POST' && req.url === '/prompt') {
        const contentType = String(req.headers['content-type'] ?? '')
          .split(';')[0]
          .trim()
          .toLowerCase()
        if (contentType !== 'application/json') {
          reply(res, 415, { detail: 'Content-Type muss application/json sein' })
          return
        }
        let raw
        try {
          raw = await readBody(req)
        } catch (error) {
          if (error?.message === 'body too large') {
            reply(res, 413, { detail: 'Nachricht zu gross' })
            // Restliche Daten verwerfen, damit die Verbindung sauber endet.
            req.resume()
            return
          }
          throw error
        }
        let body
        try {
          body = JSON.parse(raw)
        } catch {
          reply(res, 400, { detail: 'ungueltiges JSON' })
          return
        }
        const sessionId = typeof body?.sessionId === 'string' ? body.sessionId.trim() : ''
        const text = typeof body?.text === 'string' ? body.text : ''
        if (!SESSION_ID.test(sessionId)) {
          reply(res, 400, { detail: 'ungueltige Sitzungs-ID' })
          return
        }
        // Wie Rust (`chars().count()`): Unicode-Zeichen zaehlen, nicht UTF-16-Einheiten.
        if (text.trim().length === 0 || [...text].length > MAX_TEXT) {
          reply(res, 400, { detail: 'Nachricht leer oder zu lang' })
          return
        }
        try {
          await ctx.sessionController.prompt(
            {
              requestId: randomUUID(),
              sessionId,
              mode: 'queue',
              content: [{ type: 'text', text }],
            },
            AbortSignal.timeout(15000),
          )
        } catch (error) {
          reply(res, 502, { detail: String(error?.message ?? error) })
          return
        }
        reply(res, 200, { ok: true })
        return
      }
      reply(res, 404, { detail: 'not found' })
    } catch (error) {
      reply(res, 500, { detail: String(error?.message ?? error) })
    }
  })
  server.on('error', (error) => {
    console.error('[dsh-chat-bridge] Serverfehler:', error?.message ?? error)
  })
  server.listen(port, '127.0.0.1')
  ctx.effect(() => () => server.close())
}
