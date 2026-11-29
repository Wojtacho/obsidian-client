#pragma once

#include "Account.h"
#include "MicrosoftAuth.h"

#include <QDialog>
#include <QPointer>
#include <atomic>
#include <memory>

class QLabel;
class QPushButton;

class MsLoginDialog : public QDialog {
    Q_OBJECT
public:
    MsLoginDialog(const QString& clientId, QWidget* parent = nullptr);
    ~MsLoginDialog() override;

    Account account() const { return m_account; }

private:
    struct State {
        std::atomic_bool cancel{false};
        QPointer<MsLoginDialog> dialog; // only touched on the GUI thread
    };

    void showCode(const MsAuth::DeviceCode& dc);
    void setStatus(const QString& text);
    void fail(const QString& error);

    std::shared_ptr<State> m_state;
    Account m_account;
    QString m_url;
    QLabel* m_info;
    QLabel* m_code;
    QLabel* m_status;
    QPushButton* m_openBtn;
    QPushButton* m_copyBtn;
};
