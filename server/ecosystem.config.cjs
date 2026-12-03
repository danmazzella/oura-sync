// pm2 start /opt/code/oura-sync/server/ecosystem.config.cjs
// Token: `openssl rand -hex 32 > ~/.oura-upload-token && chmod 600 ~/.oura-upload-token`
const OH = process.env.OPEN_HEALTH_DIR || '/opt/code/open_health';
const DB = `${OH}/data/oura.db`;

module.exports = {
  apps: [
    {
      name: 'oura-upload',
      script: `${__dirname}/upload.mjs`,
      env: { PORT: 8091, OURA_DB: DB, OURA_BIN: `${OH}/target/release/oura` },
    },
    {
      // loopback-only (127.0.0.1:8090); cwd is the repo so it finds .venv and notes/models
      name: 'oura-dashboard',
      script: `${OH}/target/release/oura`,
      // tz 0 = use each request's ?tz= (the phone/browser's current offset, so DST just works)
      args: `--db ${DB} dashboard --port 8090 --tz-offset 0`,
      cwd: OH,
      interpreter: 'none',
    },
  ],
};
