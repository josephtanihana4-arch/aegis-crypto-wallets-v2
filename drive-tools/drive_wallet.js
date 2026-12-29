/**
 * Official Google Drive API v3 Wallet Helper for Aegis Crypto Wallets.
 * Implements:
 *  - findOrCreateAegisFolder() -> creates/finds AegisWallet folder
 *  - uploadWalletFile(localPath, fileName) -> uploads Trust Wallet V3 file to AegisWallet
 *  - copyFile(fileId, copyName) -> copies an existing Drive wallet file via files.copy
 */
const fs = require('fs');
const { GoogleAuth } = require('google-auth-library');
const { google } = require('googleapis');

async function getDriveService() {
  const auth = new GoogleAuth({
    scopes: ['https://www.googleapis.com/auth/drive.file'],
  });
  return google.drive({ version: 'v3', auth });
}

async function findOrCreateAegisFolder(service) {
  const res = await service.files.list({
    q: "name='AegisWallet' and mimeType='application/vnd.google-apps.folder' and trashed=false",
    fields: 'files(id, name)',
    pageSize: 1,
  });
  if (res.data.files && res.data.files.length > 0) {
    return res.data.files[0].id;
  }
  const folder = await service.files.create({
    requestBody: {
      name: 'AegisWallet',
      mimeType: 'application/vnd.google-apps.folder',
    },
    fields: 'id',
  });
  return folder.data.id;
}

async function uploadWalletFile(localFilePath, fileName = 'Main_Wallet_1') {
  const service = await getDriveService();
  const folderId = await findOrCreateAegisFolder(service);
  const res = await service.files.create({
    requestBody: {
      name: fileName,
      parents: [folderId],
    },
    media: {
      mimeType: 'application/octet-stream',
      body: fs.createReadStream(localFilePath),
    },
    fields: 'id, name',
  });
  return res.data;
}

async function copyFile(fileId, copyName = 'Main_Wallet_1_copy') {
  const service = await getDriveService();
  const response = await service.files.copy({
    fileId,
    requestBody: {
      name: copyName,
    },
    fields: 'id, name',
  });
  return response.data.id;
}

module.exports = { findOrCreateAegisFolder, uploadWalletFile, copyFile };
