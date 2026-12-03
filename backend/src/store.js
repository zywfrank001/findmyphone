import fs from 'node:fs';
import path from 'node:path';

/** Tiny JSON store with atomic-ish writes; adequate for a single personal device. */
export class JsonStore {
  constructor(filePath) {
    this.filePath = filePath;
    fs.mkdirSync(path.dirname(filePath), { recursive: true });
    this.data = this.#load();
  }

  #load() {
    try {
      const parsed = JSON.parse(fs.readFileSync(this.filePath, 'utf8'));
      return {
        devices: parsed.devices && typeof parsed.devices === 'object' ? parsed.devices : {},
        commands: Array.isArray(parsed.commands) ? parsed.commands : []
      };
    } catch {
      return { devices: {}, commands: [] };
    }
  }

  save() {
    const tempPath = `${this.filePath}.${process.pid}.tmp`;
    fs.writeFileSync(tempPath, JSON.stringify(this.data, null, 2), { mode: 0o600 });
    try {
      fs.renameSync(tempPath, this.filePath);
    } catch (error) {
      if (error.code === 'EEXIST' || error.code === 'EPERM') {
        fs.rmSync(this.filePath, { force: true });
        fs.renameSync(tempPath, this.filePath);
      } else {
        throw error;
      }
    }
  }
}
