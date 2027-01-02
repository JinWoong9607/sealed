import { Connectivity } from './components/Connectivity';
import { AppProvider } from './provider';
import { AppRouter } from './router';

export function App() {
  return (
    <Connectivity>
      <AppProvider>
        <AppRouter />
      </AppProvider>
    </Connectivity>
  );
}
