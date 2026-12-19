mod crypto_backup;
mod group_engine;
mod hp_import;
mod manager;
mod models;
mod muse_scripts;
mod relay;
mod sync_account;
mod updater;
mod vpn;
mod vpn_config;

use manager::AppManager;
use serde_json::Value;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use tauri::menu::{MenuBuilder, MenuItemBuilder};
use tauri::tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};
use tauri::{AppHandle, LogicalPosition, LogicalSize, Manager, State};

static QUIT_REQUESTED: AtomicBool = AtomicBool::new(false);

#[tauri::command]
async fn muse_dispatch(
  app: AppHandle,
  mgr: State<'_, Arc<AppManager>>,
  webview: tauri::Webview,
  method: String,
  args: Vec<Value>,
) -> Result<Value, String> {
  if webview.label() != "manager" {
    return Err("Hanya tampilan manajemen utama yang dapat memanggil bridge lokal".into());
  }
  mgr.dispatch(&app, &method, args).await
}

fn toggle_main_window(app: &AppHandle) {
  if let Some(win) = app.get_window("main") {
    if win.is_visible().unwrap_or(false) && win.is_focused().unwrap_or(false) {
      let _ = win.hide();
    } else {
      let _ = win.unminimize();
      let _ = win.show();
      let _ = win.set_focus();
    }
  }
}

pub fn run() {
  let app_version = env!("CARGO_PKG_VERSION").to_string();
  let mgr = Arc::new(AppManager::new(&app_version));

  tauri::Builder::default()
    .manage(Arc::clone(&mgr))
    .setup(move |app| {
      let show_item = MenuItemBuilder::with_id("tray_toggle", "Tampilkan / sembunyikan Muse Switcher").build(app)?;
      let upd_item = MenuItemBuilder::with_id("tray_update", "Periksa pembaruan…").build(app)?;
      let quit_item = MenuItemBuilder::with_id("tray_quit", "Keluar dari Muse Switcher").build(app)?;
      let tray_menu = MenuBuilder::new(app)
        .item(&show_item)
        .item(&upd_item)
        .separator()
        .item(&quit_item)
        .build()?;

      let mgr_tray = Arc::clone(&mgr);
      let mut tray_builder = TrayIconBuilder::new()
        .tooltip("Muse Switcher")
        .menu(&tray_menu)
        .on_menu_event(move |app_handle, ev| match ev.id().as_ref() {
          "tray_toggle" => toggle_main_window(app_handle),
          "tray_update" => {
            let m = Arc::clone(&mgr_tray);
            let a = app_handle.clone();
            tauri::async_runtime::spawn(async move {
              let _ = m.perform_update_check(&a, false).await;
            });
          }
          "tray_quit" => {
            vpn::shutdown();
            vpn_config::shutdown();
            QUIT_REQUESTED.store(true, Ordering::SeqCst);
            app_handle.exit(0);
          }
          _ => {}
        })
        .on_tray_icon_event(|tray, event| {
          if let TrayIconEvent::Click {
            button: MouseButton::Left,
            button_state: MouseButtonState::Up,
            ..
          } = event
          {
            toggle_main_window(tray.app_handle());
          }
        });
      if let Some(icon) = app.default_window_icon() {
        tray_builder = tray_builder.icon(icon.clone());
      }
      let _ = tray_builder.build(app)?;

      let main_window = tauri::window::WindowBuilder::new(app, "main")
        .title("Muse Switcher")
        .inner_size(1360.0, 880.0)
        .min_inner_size(980.0, 640.0)
        .build()?;

      let manager_builder =
        tauri::webview::WebviewBuilder::new("manager", tauri::WebviewUrl::App("index.html".into()))
          .disable_drag_drop_handler()
          .on_navigation(|url| {
            url.scheme() == "tauri"
              || url.domain() == Some("tauri.localhost")
              || (cfg!(dev) && url.host_str() == Some("localhost"))
          });

      // VPN per akun: nyalakan semua yang punya config, barengan.
      {
        let mgr_vpn = Arc::clone(&mgr);
        tauri::async_runtime::spawn(async move {
          mgr_vpn.autostart_account_vpns().await;
        });
      }

      // Cek update berkala (diam-diam) dari rilis repo kami; instalasi tetap
      // menunggu klik konfirmasi user di modal update.
      {
        let mgr_upd = Arc::clone(&mgr);
        let app_upd = app.handle().clone();
        tauri::async_runtime::spawn(async move {
          tokio::time::sleep(std::time::Duration::from_secs(30)).await;
          loop {
            if mgr_upd.auto_check_updates_enabled().await {
              let _ = mgr_upd.perform_update_check(&app_upd, true).await;
            }
            tokio::time::sleep(std::time::Duration::from_secs(6 * 60 * 60)).await;
          }
        });
      }

      let _manager_wv = main_window.add_child(
        manager_builder,
        LogicalPosition::new(0.0, 0.0),
        LogicalSize::new(1360.0, 880.0),
      )?;

      let app_for_ev = app.handle().clone();
      let mgr_for_ev = Arc::clone(&mgr);
      main_window.on_window_event(move |event| match event {
        tauri::WindowEvent::Resized(_)
        | tauri::WindowEvent::Moved(_)
        | tauri::WindowEvent::ScaleFactorChanged { .. } => {
          let a = app_for_ev.clone();
          let m = Arc::clone(&mgr_for_ev);
          tauri::async_runtime::spawn(async move {
            m.recompute_bounds(&a).await;
          });
        }
        tauri::WindowEvent::CloseRequested { api, .. } => {
          if !QUIT_REQUESTED.load(Ordering::SeqCst) {
            let a = app_for_ev.clone();
            let m = Arc::clone(&mgr_for_ev);
            let minimize = tauri::async_runtime::block_on(async { m.minimize_to_tray_enabled().await });
            if minimize {
              api.prevent_close();
              if let Some(win) = a.get_window("main") {
                let _ = win.hide();
              }
            }
          }
        }
        _ => {}
      });

      let app_boot = app.handle().clone();
      let mgr_boot = Arc::clone(&mgr);
      tauri::async_runtime::spawn(async move {
        mgr_boot.run_startup_tasks(&app_boot).await;
      });

      Ok(())
    })
    .invoke_handler(tauri::generate_handler![muse_dispatch])
    .build(tauri::generate_context!())
    .expect("error while building Muse Switcher Windows app")
    .run(|_, event| {
      if matches!(event, tauri::RunEvent::ExitRequested { .. } | tauri::RunEvent::Exit) {
        vpn::shutdown();
            vpn_config::shutdown();
      }
    });
}
