// Starts `tys lsp` for .tys files. Everything the editor shows (errors, security findings,
// completion, hover, outline, formatting) comes from the same compiler as the plugin.
const vscode = require('vscode');
const { LanguageClient } = require('vscode-languageclient/node');

let client;

function activate(context) {
    const config = vscode.workspace.getConfiguration('tachyonscript');
    if (!config.get('server.enabled', true)) return;
    const command = config.get('server.path', 'tys') || 'tys';
    // A .bat launcher only runs through the Windows shell, which needs paths with spaces quoted.
    const windows = process.platform === 'win32';
    const serverOptions = {
        command: windows && command.includes(' ') ? `"${command}"` : command,
        args: ['lsp'],
        options: { shell: windows }
    };
    const clientOptions = {
        documentSelector: [{ scheme: 'file', language: 'tachyonscript' }],
        synchronize: { fileEvents: vscode.workspace.createFileSystemWatcher('**/*.tys') }
    };
    client = new LanguageClient('tachyonscript', 'TachyonScript', serverOptions, clientOptions);
    client.start().catch(error => {
        vscode.window.showWarningMessage(
            `TachyonScript: could not start "${command} lsp" (${error.message}). ` +
            'Set tachyonscript.server.path to the tys tool (Java 21+ required). Highlighting still works.');
    });
    context.subscriptions.push({ dispose: () => client && client.stop() });
}

function deactivate() {
    return client ? client.stop() : undefined;
}

module.exports = { activate, deactivate };
