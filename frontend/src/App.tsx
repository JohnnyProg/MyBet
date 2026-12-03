import ClientView from './views/ClientView';
import AdminView from './views/AdminView';

/**
 * Two views only, so no router library: the path picks the view and the nav links are plain
 * anchors (a full page load is fine). Nginx and the Vite dev server serve index.html for any path.
 */
export default function App() {
  const isAdmin = window.location.pathname.replace(/\/+$/, '') === '/admin';

  return (
    <>
      <header className="topbar">
        <span className="brand">BetStream</span>
        <nav>
          <a href="/" className={isAdmin ? '' : 'active'}>Client</a>
          <a href="/admin" className={isAdmin ? 'active' : ''}>Admin / X-Ray</a>
        </nav>
      </header>
      <main>{isAdmin ? <AdminView /> : <ClientView />}</main>
    </>
  );
}
