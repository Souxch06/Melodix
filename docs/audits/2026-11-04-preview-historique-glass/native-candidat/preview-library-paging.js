    // Saved albums and followed artists: the bridge's whole-library read shares one 1000-item cap across
    // playlists, albums, artists and podcasts, and drops HTTP errors. This reads one category with Spotify's own
    // libraryV3 filter, page by page, and says why a list is empty or short. Never controls playback.
    // Evaluated from melodix_settings.js right after the shell (the shell is at its injection ceiling);
    // libraryCategory() is the shell's requestedLibraryCategory.
    var previewLibraryEpoch = 0, previewLibraryRetryKey = '';
    async function previewLoadLibrary(key, renewed) {
        var epoch = ++previewLibraryEpoch, token = window.spotAuthToken, rows = [], seen = {}, offset = 0, total = null;
        var album = key === 'albums', noun = album ? 'albums' : 'artistes';
        function mine() { return epoch === previewLibraryEpoch && libraryCategory() === key; }
        function live() { return mine() && window.spotAuthToken === token; }
        function send(extra) { if (live()) sendNativeUiData('media:' + key, rows.concat(extra || [])); }
        function info(title, subtitle) { return {title: title, subtitle: subtitle, settingValue: 'Info', uri: ''}; }
        function stop(status) {
            if (!live()) return true;
            previewLibraryRetryKey = key;
            send([info(rows.length ? 'Liste incomplète' : 'Liste des ' + noun + ' indisponible', status === 401 || status === 403 ?
                'Spotify a refusé l’accès (HTTP ' + status + ' : session expirée ?).' : status ? 'Spotify a répondu HTTP ' + status + '.' : 'Réseau indisponible ou réponse invalide.'),
                {title: 'Réessayer', subtitle: 'Une nouvelle tentative', uri: 'melodix:retry-collection'}]);
            return true;
        }
        if (!/^Bearer \S+$/.test(String(token || ''))) return stop(0);
        var hash = window.spHashes && window.spHashes.libraryV3;
        if (!/^[a-f0-9]{64}$/i.test(String(hash || ''))) hash = '0082bf82412db50128add72dbdb73e2961d59100b9cbf41fb25c568bd8bc358b';
        for (var page = 0; page < 40; page++) {
            var headers = {'Authorization': token, 'Content-Type': 'application/json;charset=UTF-8', 'app-platform': 'WebPlayer', 'spotify-app-version': '1.2.40.0'};
            if (window.spotCliToken) headers['Client-Token'] = window.spotCliToken;
            var body = JSON.stringify({variables: {filters: [album ? 'Albums' : 'Artists'], order: null, textFilter: '', features: ['LIKED_SONGS', 'YOUR_EPISODES_V2', 'PRERELEASES', 'EVENTS'],
                limit: 50, offset: offset, flatten: false, expandedFolders: [], folderUri: null, includeFoldersWhenFlattening: true},
                operationName: 'libraryV3', extensions: {persistedQuery: {version: 1, sha256Hash: hash}}});
            var status = 0, data = null;
            for (var attempt = 0; ; attempt++) {
                try {
                    var r = await window.fetch('https://api-partner.spotify.com/pathfinder/v2/query', {method: 'POST', mode: 'cors', credentials: 'include', headers: headers, body: body});
                    status = r.status; data = r.ok ? await r.json() : null;
                } catch (_) { status = 0; data = null; }
                // An expired stored token: Spotify's page issues a fresh one. Start over once while nothing is shown.
                if (!live()) return !renewed && !rows.length && mine() ? previewLoadLibrary(key, true) : true;
                // Rate limit, server error or lost network is often momentary: two more tries, then disclosed.
                if (data || attempt >= 2 || !(status === 0 || status === 429 || status >= 500)) break;
                await new Promise(function(done) { window.setTimeout(done, 800 * (attempt + 1)); });
                if (!live()) return true;
            }
            var list = data && data.data && data.data.me && data.data.me.libraryV3;
            // Spotify does not accept the filter (400 or a GraphQL error) on the first page: the bridge's read takes over.
            if (!page && (status === 400 || (data && !list))) return false;
            if (status === 401 && !renewed && !rows.length) {
                for (var w = 0; w < 10 && window.spotAuthToken === token; w++) await new Promise(function(done) { window.setTimeout(done, 400); });
                if (window.spotAuthToken !== token && mine()) return previewLoadLibrary(key, true);
            }
            if (!list || !Array.isArray(list.items)) return stop(data ? 0 : status);
            if (Number.isSafeInteger(list.totalCount)) total = list.totalCount;
            list.items.forEach(function(elem) {
                var wrap = elem && elem.item || elem || {}, d = wrap.data || wrap;
                var uri = String(d.uri || wrap._uri || ''), name = String(d.name || d.profile && d.profile.name || '').trim();
                if (!new RegExp('^spotify:' + (album ? 'album' : 'artist') + ':[a-z0-9]+$', 'i').test(uri) || !name || seen[uri]) return;
                seen[uri] = 1;
                var src = (album ? d.coverArt : d.visuals && d.visuals.avatarImage) || {}, image = '';
                (src.sources || []).forEach(function(s) { var url = safeSpotifyImage(s && s.url); if (url && (!image || (s.width || 0) <= 640)) image = url; });
                var by = album && d.artists && d.artists.items || [];
                rows.push({title: name.slice(0, 120), subtitle: album ? by.map(function(a) { return a && a.profile && a.profile.name || ''; }).filter(Boolean).join(', ').slice(0, 160) : 'Artiste', image: image, uri: uri});
            });
            offset += list.items.length;
            if (list.items.length < 50 || (total !== null && offset >= total)) {
                previewLibraryRetryKey = '';
                send(rows.length ? [] : [info(album ? 'Aucun album enregistré' : 'Aucun artiste suivi', 'Ta bibliothèque Spotify n’en contient pas.')]);
                return true;
            }
            if (page === 0 || page % 4 === 3) send([info('Chargement des ' + noun, 'La suite arrive…')]);
        }
        return stop(0);
    }
    // Called by the shell's openLibraryCategory. Resolves false when Spotify does not accept the filter.
    window.__sfLoadLibrary = function(key) {
        return previewLoadLibrary(key).catch(function() {
            if (libraryCategory() !== key) return true;
            previewLibraryRetryKey = key;
            sendNativeUiData('media:' + key, [{title: 'Liste indisponible', subtitle: 'Erreur interne de Melodix pendant la lecture de la liste.', settingValue: 'Info', uri: ''},
                {title: 'Réessayer', subtitle: 'Une nouvelle tentative', uri: 'melodix:retry-collection'}]);
            return true;
        });
    };
    var previewRetryCollection = window.__sfRetryCollection, previewOpenCollection = window.__sfOpenCollection;
    window.__sfRetryCollection = function() {
        var key = previewLibraryRetryKey;
        previewLibraryRetryKey = '';
        return key ? openLibraryCategory(key) : previewRetryCollection();
    };
    window.__sfOpenCollection = function() { previewLibraryRetryKey = ''; return previewOpenCollection.apply(this, arguments); };
