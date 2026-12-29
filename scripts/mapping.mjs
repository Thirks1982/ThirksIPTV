// GitHub Actions artifacts on a public repo can be downloaded by other users.
// Derive a separate, per-build encryption key from the exact backed-up keystore
// bytes. Never export the signing key or pass a password on the command line.
import { createCipheriv, createDecipheriv, hkdfSync, randomBytes } from 'node:crypto'
import { readFileSync, writeFileSync } from 'node:fs'

const [, , mode, keystore, input, output] = process.argv
if (!['seal', 'open'].includes(mode) || !output)
  throw new Error('Usage: node scripts/mapping.mjs seal|open KEYSTORE INPUT OUTPUT')

const header = Buffer.from('ThirksIPTV R8 mapping v1')
const source = readFileSync(input)
const secret = readFileSync(keystore)
if (!source.length || !secret.length) throw new Error('Empty input')
const encrypt = mode === 'seal'
if (!encrypt && (source.length <= header.length + 60 || !source.subarray(0, header.length).equals(header)))
  throw new Error('Invalid mapping archive')
const salt = encrypt ? randomBytes(32) : source.subarray(header.length, header.length + 32)
const nonce = encrypt ? randomBytes(12) : source.subarray(header.length + 32, header.length + 44)
const key = hkdfSync('sha256', secret, salt, header, 32)
const options = { authTagLength: 16 }
const cipher = encrypt ? createCipheriv('aes-256-gcm', key, nonce, options)
                       : createDecipheriv('aes-256-gcm', key, nonce, options)
cipher.setAAD(header)
if (!encrypt) cipher.setAuthTag(source.subarray(-16))
const data = cipher.update(encrypt ? source : source.subarray(header.length + 44, -16))
const end = cipher.final() // Authenticate before creating a plaintext file.
const result = encrypt ? [header, salt, nonce, data, end, cipher.getAuthTag()] : [data, end]
writeFileSync(output, Buffer.concat(result), { mode: 0o600, flag: 'wx' })
